package com.zest.mindforgeai.service.support.chat;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zest.mindforgeai.client.ai.chat.dto.RagSource;
import com.zest.mindforgeai.mapper.ChatSourceMapper;
import com.zest.mindforgeai.mapper.DocumentChunkMapper;
import com.zest.mindforgeai.mapper.DocumentMapper;
import com.zest.mindforgeai.pojo.entity.ChatSource;
import com.zest.mindforgeai.pojo.entity.Document;
import com.zest.mindforgeai.pojo.entity.DocumentChunk;
import com.zest.mindforgeai.pojo.entity.KnowledgeBase;
import com.zest.mindforgeai.pojo.vo.SearchHitVO;
import com.zest.mindforgeai.pojo.vo.SourceVO;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * AI 返回的引用 → 前端 VO / chat_source 落库。
 * <p>
 * 向量库只给 {@code doc46-chunk0} 这种外部标识，这里按
 * {@code (documentId, chunkIndex)} 反查真正的 document_chunk.id；
 * MySQL 里已经找不到的悬空引用直接跳过，避免前端点进去 404。
 */
@Slf4j
@Component
public class RagSourceResolver {

    private final ChatSourceMapper sourceMapper;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final KnowledgeBaseService knowledgeBaseService;

    public RagSourceResolver(ChatSourceMapper sourceMapper,
                             DocumentMapper documentMapper,
                             DocumentChunkMapper chunkMapper,
                             KnowledgeBaseService knowledgeBaseService) {
        this.sourceMapper = sourceMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.knowledgeBaseService = knowledgeBaseService;
    }

    /** 聊天引用：不带正文，落库与返回给前端共用同一份结果。 */
    public List<SourceVO> toSourceVOs(List<RagSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return List.of();
        }

        List<Long> documentIds = extractDistinctDocumentIds(sources);
        Map<Long, Document> docMap = loadDocumentsByIds(documentIds);
        Map<String, Long> chunkIdMap = loadChunkIdMap(documentIds);

        List<SourceVO> result = new ArrayList<>(sources.size());
        for (RagSource src : sources) {
            SourceVO sourceVO = buildSourceVO(src, docMap, chunkIdMap);
            if (sourceVO != null) {
                result.add(sourceVO);
            }
        }
        return result;
    }

    /** 存引用来源，同时返回给前端的 VO。 */
    public List<SourceVO> saveSources(Long messageId, List<RagSource> sources) {
        List<SourceVO> result = toSourceVOs(sources);

        for (SourceVO vo : result) {
            sourceMapper.insert(new ChatSource()
                    .setMessageId(messageId)
                    .setDocumentId(Long.valueOf(vo.getDocumentId()))
                    .setChunkId(Long.valueOf(vo.getChunkId()))
                    .setPageNo(vo.getPageNo())
                    .setRelevanceScore(vo.getScore() == null
                            ? null : BigDecimal.valueOf(vo.getScore()))
                    .setSourceTitle(vo.getDocumentName())
                    .setCreatedAt(LocalDateTime.now()));
        }
        return result;
    }

    /**
     * 检索结果 → 搜索页的 VO：带正文，并补上来源知识库名。
     */
    public List<SearchHitVO> toSearchHits(List<RagSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return List.of();
        }

        List<Long> documentIds = extractDistinctDocumentIds(sources);
        Map<Long, Document> docMap = loadDocumentsByIds(documentIds);
        Map<String, Long> chunkIdMap = loadChunkIdMap(documentIds);
        Map<Long, KnowledgeBase> kbMap = loadKnowledgeBases(docMap);

        List<SearchHitVO> hits = new ArrayList<>(sources.size());
        for (RagSource src : sources) {
            SearchHitVO hit = buildSearchHit(src, docMap, chunkIdMap, kbMap);
            if (hit != null) {
                hits.add(hit);
            }
        }
        return hits;
    }

    private SourceVO buildSourceVO(RagSource src,
                                   Map<Long, Document> docMap,
                                   Map<String, Long> chunkIdMap) {
        Long documentId = parseLong(src.documentId());
        if (documentId == null) {
            log.warn("[method=toSourceVOs] AI 服务返回的引用缺少 documentId，已跳过：{}", src);
            return null;
        }
        Document doc = docMap.get(documentId);
        if (doc == null) {
            log.warn("[method=toSourceVOs] 引用所属文档不存在或已删除（documentId={}），已跳过", documentId);
            return null;
        }

        Long chunkId = chunkIdMap.get(chunkKey(documentId, src.chunkIndex()));
        if (chunkId == null) {
            // 分块可能刚被重处理过（先删后插），向量库还是旧的 —— 这种悬空引用直接跳过，
            // 总比让前端点进去报 404 好
            log.warn("[method=toSourceVOs] 找不到对应的分块（documentId={} chunkIndex={} vectorId={}），已跳过",
                    documentId, src.chunkIndex(), src.chunkId());
            return null;
        }

        ChatSource source = new ChatSource()
                .setDocumentId(documentId)
                .setChunkId(chunkId)
                .setPageNo(src.chunkIndex())
                .setRelevanceScore(src.score() == null
                        ? null : BigDecimal.valueOf(src.score()));

        return SourceVO.of(source, doc.getFileName());
    }

    private SearchHitVO buildSearchHit(RagSource src,
                                       Map<Long, Document> docMap,
                                       Map<String, Long> chunkIdMap,
                                       Map<Long, KnowledgeBase> kbMap) {
        Long documentId = parseLong(src.documentId());
        Document doc = documentId == null ? null : docMap.get(documentId);
        if (doc == null) {
            log.warn("[method=toSearchHits] 检索命中的文档不存在或已删除（documentId={}），已跳过", src.documentId());
            return null;
        }

        Long chunkId = chunkIdMap.get(chunkKey(documentId, src.chunkIndex()));
        if (chunkId == null) {
            log.warn("[method=toSearchHits] 找不到对应的分块（documentId={} chunkIndex={}），已跳过",
                    documentId, src.chunkIndex());
            return null;
        }

        SearchHitVO hit = new SearchHitVO();
        hit.setDocumentId(String.valueOf(documentId));
        hit.setDocumentName(doc.getFileName());
        hit.setChunkId(String.valueOf(chunkId));
        hit.setChunkIndex(src.chunkIndex());
        // 与聊天引用保持一致：pageNo 取 chunkIndex（分块序号即页码口径）
        hit.setPageNo(src.chunkIndex());
        hit.setContent(src.content());
        hit.setScore(src.score());

        KnowledgeBase kb = doc.getKnowledgeBaseId() == null ? null : kbMap.get(doc.getKnowledgeBaseId());
        if (kb != null) {
            hit.setKnowledgeBaseId(String.valueOf(kb.getId()));
            hit.setKnowledgeBaseName(kb.getName());
            hit.setFromSystemKb(Integer.valueOf(1).equals(kb.getIsSystem()));
        } else if (doc.getKnowledgeBaseId() != null) {
            // 知识库被删了（逻辑删）但文档还在 —— 标出 id 与名字缺失，别塞假名字
            hit.setKnowledgeBaseId(String.valueOf(doc.getKnowledgeBaseId()));
            hit.setFromSystemKb(false);
        }
        return hit;
    }

    private List<Long> extractDistinctDocumentIds(List<RagSource> sources) {
        return sources.stream()
                .map(s -> parseLong(s.documentId()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private Map<Long, Document> loadDocumentsByIds(List<Long> documentIds) {
        if (documentIds.isEmpty()) {
            return Map.of();
        }
        return documentMapper.selectList(Wrappers.<Document>lambdaQuery()
                        .select(Document::getId, Document::getFileName, Document::getKnowledgeBaseId)
                        .in(Document::getId, documentIds))
                .stream()
                .collect(Collectors.toMap(Document::getId, d -> d, (a, b) -> a));
    }

    private Map<String, Long> loadChunkIdMap(List<Long> documentIds) {
        if (documentIds.isEmpty()) {
            return Map.of();
        }
        return chunkMapper.selectList(Wrappers.<DocumentChunk>lambdaQuery()
                        .select(DocumentChunk::getId, DocumentChunk::getDocumentId,
                                DocumentChunk::getChunkIndex)
                        .in(DocumentChunk::getDocumentId, documentIds))
                .stream()
                .collect(Collectors.toMap(
                        c -> chunkKey(c.getDocumentId(), c.getChunkIndex()),
                        DocumentChunk::getId,
                        (a, b) -> a));
    }

    private Map<Long, KnowledgeBase> loadKnowledgeBases(Map<Long, Document> docMap) {
        Set<Long> kbIds = docMap.values().stream()
                .map(Document::getKnowledgeBaseId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (kbIds.isEmpty()) {
            return Map.of();
        }
        return knowledgeBaseService.listByIds(kbIds).stream()
                .collect(Collectors.toMap(KnowledgeBase::getId, kb -> kb, (a, b) -> a));
    }

    /** 分块在「文档 + 序号」维度上的唯一键，用来把向量库的引用映射回数据库 id */
    private String chunkKey(Long documentId, Integer chunkIndex) {
        return documentId + ":" + (chunkIndex == null ? -1 : chunkIndex);
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            log.warn("AI 服务返回的 id 不是数字：{}", value);
            return null;
        }
    }
}