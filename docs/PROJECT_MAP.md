# MindForge AI 项目全景地图

> 用途：作为「逐模块吃透」的索引。**按一次请求的生命周期组织**，而不是按包名罗列 ——
> 读代码时最容易断的是「这个类到底在链路的哪一段」，按链路走一遍就通了。
>
> 数据来源：2026-12-05 实测（接口数、表数、权限码均从代码 / 库中统计）。

## 0. 三个仓库与职责边界

| 仓库 | 路径 | 职责 | 不做什么 |
| :--- | :--- | :--- | :--- |
| Java 后端 | `D:\java_IDEA\maven_code\mindforge-ai` | 领域模型、数据权属、鉴权、事务、异步任务、审计 | 不做模型推理、不做文档解析 |
| Python AI | `D:\pythoncode\mindforge-ai-service` | 解析 / 分块 / 向量化 / 检索 / 生成 / Agent 工具循环 | 不连业务库、不判权限、不持存储密钥 |
| Vue 前端 | `D:\Vue\mindforge` | 双端（user / admin）+ 共享类型与主题 | 不做业务规则判定 |

规模：Java 192 个接口 / 38 张业务表 / 60 条权限码（app 31 + admin 29）/ 59 个测试类 664 个用例；
Python 42 个模块；前端 238 个源文件（user 22 视图 + admin 15 视图）。

---

## 1. 一次普通请求的完整链路

以 `POST /api/app/resumes/{id}/optimize`（简历优化，慢接口）为例：

```text
浏览器
  │  ① Authorization: Bearer <JWT>
  ▼
Nginx（deploy/nginx/nginx.conf）
  │  · 覆盖 X-Forwarded-For 为 $remote_addr（不信任客户端自带值）
  │  · SSE 路径关 buffering
  ▼
Tomcat → context-path /api 被剥掉
  ▼
[过滤器链] config/security/SecurityConfig#filterChain
  │  ② RateLimitFilter         按 IP 的滑动窗口（Redis），认证接口更严
  │  ③ JwtAuthenticationFilter 解析 token → LoginUser → SecurityContext
  │     └─ 命中 security/UserAuthCacheServiceImpl 的 Redis 缓存，未命中才查库
  │  ④ InternalTokenFilter     /internal/** 校验 X-Service-Token（另一条独立链路）
  ▼
[方法级鉴权] @PreAuthorize("hasAuthority('app:resume:optimize')")
  │  权限码来自 sys_permission，经 role → permission 关联查得
  ▼
[Controller] controller/user/ResumeController#optimize
  │  只做：参数校验（@Valid）+ 调 service + 包 Result
  ▼
[Service] service/impl/ResumeServiceImpl#optimize
  │  1. requireOwned(id)        归属校验（不是自己的 → 404，不区分「不存在」）
  │  2. aiQuotaService.consume  配额闸门（Redis 日计数）
  │  3. 查缓存                  mf:resume:opt:v1:{userId}:{sha256}
  │  4. aiServiceClient.analyzeResume(...)   ← 出 Java 边界
  │  5. 写缓存 + 审计
  ▼
[外部客户端] client/AiServiceClient
  │  · 统一 X-Service-Token
  │  · connect-timeout 3s / read-timeout 660s（必须大于 Python 最坏耗时）
  │  · 把 Python 的错误码原样翻回 ErrorCode
  ▼
[Python] app/api/internal.py → app/services/resume.py → llm.py
  │  · core/security.py 校验同一个 token
  │  · 无状态：只算，不存业务数据
  ▼
[异常出口] handler/GlobalExceptionHandler
  · BizException        → 原样 code + 安全文案
  · DataAccessException → 50001（SQL / 表名 / 堆栈只进日志）
  · 其他 Exception      → 50001「系统内部异常」
  · 响应已提交（SSE）    → 不写响应体，只记 debug
```

**读代码的顺序建议**：`SecurityConfig` → 目标 Controller → 对应 ServiceImpl → `AiServiceClient` → Python 同名 service。

---

## 2. 分层地图（Java）

### 2.1 入口与配置

| 位置 | 作用 |
| :--- | :--- |
| `MindforgeAiApplication` | 启动类，`@EnableScheduling` / `@EnableAsync` |
| `config/security/SecurityConfig` | 白名单、无状态策略、过滤器顺序 |
| `config/AsyncTaskConfig` | `aiTaskExecutor`：core 4 / max 16 / queue 200 / AbortPolicy |
| `config/ChatStreamConfig` | `chatStreamExecutor`：SSE 专用池，池满直接拒绝 |
| `config/MybatisPlusConfig` | 分页插件、逻辑删除 |
| `config/JacksonConfig` | 时间格式、Long → String（防前端精度丢失） |
| `common/properties/*` | 所有 `mindforge.*` 配置的类型化绑定 |

### 2.2 安全

| 位置 | 作用 |
| :--- | :--- |
| `JwtAuthenticationFilter` | 解析 access token，写 SecurityContext |
| `InternalTokenFilter` | `/internal/**` 的服务间令牌，fail-safe（没配就全拒） |
| `RateLimitFilter` | Redis 滑动窗口；认证接口独立配额 |
| `LoginAttemptServiceImpl` | 账号 + IP 双维度失败锁定 |
| `UserAuthCacheServiceImpl` | 鉴权结果 Redis 缓存，改权限后主动 evict |
| `utils/ClientIpResolver` | 只在 `trust-forwarded-headers=true` 时读 XFF，且取最后一跳 |

### 2.3 控制器（192 个端点）

| 分组 | 目录 | 说明 |
| :--- | :--- | :--- |
| 用户端 | `controller/user` | 22 个类，业务主战场 |
| 管理端 | `controller/admin` | 用户 / 角色 / 权限 / 模型 / Prompt / 审计 / 用量 |
| 内部 | `controller/internal` | 只给 Python 调，`X-Service-Token` |

### 2.4 服务与事务约定

- **慢接口不开事务**：调模型的 service 方法刻意不加 `@Transactional`，落库用 `TransactionTemplate` 单独包。
  原因：660 秒的读超时会把数据库连接占死。
- **快接口用 `@Transactional(rollbackFor = Exception.class)`**。
- **归属校验统一抛 404**，不抛 403 —— 避免通过 403 反推「这个 id 存在」。

### 2.5 数据层（38 张表）

| 域 | 表 |
| :--- | :--- |
| 身份 | `user` `sys_role` `sys_permission` `sys_user_role` `sys_role_permission` `sys_refresh_token` |
| 文件 | `sys_file` |
| 知识库 | `knowledge_base` `document` `document_chunk` |
| 对话 | `conversation` `chat_message` `chat_source` `chat_message_tool_trace` |
| 求职 | `resume` `resume_skill` `job` `job_skill` `job_offer` `job_event` `resume_job_analysis` `salary_estimate` |
| 面试 | `interview` `interview_question` `interview_report` |
| 运营 | `sys_ai_model` `sys_prompt` `ai_usage_record` `sys_audit_log` `sys_alert` `recycle_bin` |
| 归档 | `sys_audit_log_archive` `sys_alert_archive` `deleted_data_archive` |
| 任务 | `sys_async_task` `user_ai_task` |
| Agent | `sys_agent_tool` `sys_agent_skill` |

⚠️ 已接入 Flyway：`src/main/resources/db/migration/V1__baseline_schema.sql` 在启动时自动建表；
`script/sql/` 保留为不启用 Flyway 时的参考脚本与历史增量记录，改动表结构应新增 `V2__xxx.sql` 而不是改 V1。

### 2.6 异步长任务（最容易被问到的部分）

```text
submitTask (@Transactional)
  ├─ 校验归属 → 幂等查活跃任务（快路径）
  ├─ 线程池水位检查（池满 → 42901）
  ├─ insert sys_async_task (PENDING)
  │    └─ 并发撞 uk_user_type_biz_active → 捕获 DuplicateKeyException，复用赢家任务
  └─ dispatchAfterCommit ──► 事务提交后 ──► @Async execute()
                                              ├─ 检查取消标记（排队期间可能已取消）
                                              ├─ 分阶段 updateStage + SSE 广播
                                              ├─ 业务调用（简历优化 / 匹配 / 出题 / 报告）
                                              └─ handleSuccess / handleFailure
                                                 （条件更新，只允许非终态 → 终态）

取消：markCancelled(Redis 2h) → 状态 FAILED/CANCELLED → 执行线程在阶段边界看到标记即退出
自愈：查询时发现超过 15 分钟未终态 → 置 FAILED/TIMED_OUT
```

⚠️ `AsyncTaskBroadcaster` 与 `InterviewServiceImpl.inFlightIds` 都是**进程内状态**，多副本部署会失效。

### 2.7 定时任务

| 类 | 频率 | 作用 |
| :--- | :--- | :--- |
| `RefreshTokenCleanupTask` | 每天 03:10 | 清理过期 refresh token |
| `DataArchiveTask` | 每天 03:40 | 审计 / 告警归档 |
| `DataRetentionTask` | 按配置 | 物理删除超期逻辑删除数据（默认关闭） |
| `RecycleBinCleanupTask` | 每天 | 回收站到期清理 |
| `ReminderTask` | 每小时 | 面试 / 笔试提前 24h 邮件提醒 |
| `DocumentClaimTimeoutTask` | 每 10 分钟 | 收回 Python 认领后超时未回写的文档 |
| `AsyncTaskCleanupTask` | 启动 + 每 5 分钟 | 孤儿任务 / 超时任务置失败 |
| `FilePurgeTask` | 每天 03:20 | 清理已删除文件的 OSS 对象（恢复窗口默认 30 天） |

---

## 3. Python AI 服务

### 3.1 两条入口

| 方向 | 入口 | 说明 |
| :--- | :--- | :--- |
| Java → Python | `app/api/internal.py` | 对话、解析、匹配、出题、报告、薪酬、Agent 配置 |
| Python → Java | `app/worker/poller.py` | 每 5 秒 claim 待处理文档，串行跑流水线后回写 |

### 3.2 模块职责

| 模块 | 职责 |
| :--- | :--- |
| `services/parser.py` | PDF / DOCX / Markdown / 图片 OCR，`ParseError` 分类 |
| `services/splitter.py` | 分块（chunk_size / overlap 可配） |
| `services/embedding.py` | 向量化，`EmbeddingCallError` |
| `services/vector_store.py` | ChromaDB 持久化，每 12 轮清理一次 |
| `services/bm25_store.py` | 稀疏检索，与向量结果融合 |
| `services/rerank.py` | 交叉编码重排 |
| `services/rag.py` | 双轨检索编排（私有库 + 官方智库） |
| `services/agent.py` / `agent_tools.py` / `mcp_client.py` | Agent 工具循环、MCP 工具发现 |
| `services/agent_store.py` / `prompt_store.py` / `ai_config.py` | 从 Java 拉配置，60s 热刷新，拉不到回退本地 |
| `core/security.py` | 服务间 token 校验 |
| `core/ssrf.py` | URL 抓取的 SSRF 防护 |

### 3.3 错误契约

Python 的 `code` 与 Java `ErrorCode` 是**同一套数值**，Java 侧 `ErrorCode.fromCode()` 翻回枚举，
所以「扫描件 PDF 读不出字」(42201) 不会退化成笼统的「AI 服务异常」。

---

## 4. 前端

### 4.1 结构

```text
apps/user    求职者端（22 视图）
apps/admin   运营后台（15 视图）
packages/shared
  ├─ types.ts        与后端 VO/DTO 对应的手写类型
  ├─ http.ts         统一请求、BizError、401 自动 refresh
  ├─ permission.ts   权限码 → 路由/菜单映射
  └─ theme.ts        设计令牌
```

### 4.2 关键约定

- **类型是手写的**，后端改字段前端不会编译报错 —— 所以 `ContractApiTest` 专门守响应形状。
- **流式对话不能用 `EventSource`**：要带请求体，用 `fetch` + 读 `response.body`。
- **401 自动续期**：`http.ts` 拦截，refresh 失败才跳登录。
- **AI 状态 / 额度是辅助信息**：接口失败不阻塞首页渲染。

---

## 5. 建议的逐模块讲解顺序

1. **安全链路**：JWT → RBAC → 限流 → 异常出口（一次讲透，后面都复用）
2. **简历域**：上传 → 解析（同步慢接口）→ 优化（缓存 + 配额）→ 采纳改写
3. **职位域**：JD 录入 → 解析 → 看板状态机 → 日程抽取
4. **匹配与薪酬**：两个「读两份数据 + 调模型 + 落库」的典型
5. **面试域**：出题 → 作答评分 → 报告 → 错题重练（含 `inFlightIds` 的局限）
6. **知识库与 RAG**：上传 → poller 认领 → 解析分块向量化 → 双轨检索 → 对话引用
7. **Agent**：工具注册 → 循环 → 轨迹分表 → 前端回放
8. **异步任务**：为什么需要、事务后派发、取消、自愈、多实例缺口
9. **运营后台**：用户 / 角色 / 权限、模型配置加密、Prompt 热刷新、用量与审计
10. **部署与运维**：Nginx、Docker、备份、监控缺口

每讲一个模块，固定回答四个问题：**入口在哪 / 数据写哪 / 失败怎么表现 / 哪里会撑不住**。
