package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zest.mindforgeai.common.query.SortSupport;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.DocumentChunkMapper;
import com.zest.mindforgeai.mapper.DocumentMapper;
import com.zest.mindforgeai.pojo.entity.Document;
import com.zest.mindforgeai.pojo.entity.DocumentChunk;
import com.zest.mindforgeai.pojo.vo.ChunkVO;
import com.zest.mindforgeai.pojo.vo.PageResultVO;
import com.zest.mindforgeai.service.ChunkService;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;

/**
 * 文档分块查询实现。
 *
 * @author crx
 * @since 2026-10-07
 */
@Slf4j
@Service
public class ChunkServiceImpl implements ChunkService {

    /** 管理端分页大小上限 —— 分块正文可能很长，不限制会把响应撑爆 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 允许前端排序的字段（白名单）—— MyBatis-Plus 的排序是拼 SQL 的，
     *  不在白名单里的字段一律 40001，绝不把它拼进 SQL。 */
    private static final Map<String, SFunction<DocumentChunk, ?>> SORTABLE = Map.of(
            "chunkIndex", DocumentChunk::getChunkIndex,
            "tokenCount", DocumentChunk::getTokenCount);

    private final DocumentChunkMapper chunkMapper;
    private final DocumentMapper documentMapper;
    private final com.zest.mindforgeai.mapper.KnowledgeBaseMapper knowledgeBaseMapper;

    public ChunkServiceImpl(DocumentChunkMapper chunkMapper,
                            DocumentMapper documentMapper,
                            com.zest.mindforgeai.mapper.KnowledgeBaseMapper knowledgeBaseMapper) {
        this.chunkMapper = chunkMapper;
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
    }

    @Override
    public ChunkVO getForCurrentUser(Long chunkId) {
        DocumentChunk chunk = chunkMapper.selectById(chunkId);
        if (chunk == null) {
            throw new BizException(ErrorCode.CHUNK_NOT_FOUND);
        }

        // ★ 访问权限校验：本人拥有 或 属于官方全局智库
        if (!Objects.equals(chunk.getUserId(), SecurityUtils.getUserId())) {
            com.zest.mindforgeai.pojo.entity.KnowledgeBase kb = knowledgeBaseMapper.selectById(chunk.getKnowledgeBaseId());
            if (kb == null || !Integer.valueOf(1).equals(kb.getIsSystem())) {
                log.warn("用户 {} 试图访问不属于自己的分块 {}（属于用户 {}）",
                        SecurityUtils.getUserId(), chunkId, chunk.getUserId());
                throw new BizException(ErrorCode.CHUNK_NOT_FOUND);
            }
        }

        // 所属文档也要在（逻辑删除的文档，MP 的 selectById 会自动过滤掉）。
        // 文档删了但分块还留着的情况是存在的 —— 分块是物理删除、文档是逻辑删除，
        // 两者的清理时机不同步。
        Document doc = documentMapper.selectById(chunk.getDocumentId());
        if (doc == null) {
            throw new BizException(ErrorCode.CHUNK_NOT_FOUND);
        }

        return ChunkVO.of(chunk, doc);
    }

    @Override
    public PageResultVO<ChunkVO> pageByDocument(Long documentId, int page, int pageSize,
                                                String sortBy, String sortOrder) {
        // 管理端不校验归属（管理员本来就能看所有人的文档），
        // 但要确认文档存在 —— 否则「文档 id 打错」会静默返回空列表，排查起来很费劲
        Document doc = documentMapper.selectById(documentId);
        if (doc == null) {
            throw new BizException(ErrorCode.DOCUMENT_NOT_FOUND);
        }

        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);

        LambdaQueryWrapper<DocumentChunk> wrapper = new LambdaQueryWrapper<DocumentChunk>()
                .eq(DocumentChunk::getDocumentId, documentId);
        // 分块默认按 chunkIndex 升序 —— 它天然有顺序，倒着看没有意义
        SortSupport.applyTo(wrapper, sortBy, sortOrder, SORTABLE,
                DocumentChunk::getChunkIndex, true);

        IPage<DocumentChunk> result = chunkMapper.selectPage(
                new Page<>(safePage, safeSize), wrapper);

        // 所有分块都属于同一个文档，doc 复用一次就行，不用每条都查
        return PageResultVO.of(result,
                result.getRecords().stream().map(c -> ChunkVO.of(c, doc)).toList());
    }
}
