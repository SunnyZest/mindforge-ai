# MindForge AI（心铸智聘）

<p align="center">
  <strong>基于 Spring Boot 3.5 + Python FastAPI + Vue 3 的个人求职工作台</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-21-orange?style=flat-square&logo=openjdk" alt="Java 21" />
  <img src="https://img.shields.io/badge/Spring%20Boot-3.5.16-brightgreen?style=flat-square&logo=springboot" alt="Spring Boot 3.5.16" />
  <img src="https://img.shields.io/badge/Python-3.12-blue?style=flat-square&logo=python" alt="Python 3.12" />
  <img src="https://img.shields.io/badge/FastAPI-0.142+-009688?style=flat-square&logo=fastapi" alt="FastAPI" />
  <img src="https://img.shields.io/badge/Vue-3.5-4FC08D?style=flat-square&logo=vuedotjs" alt="Vue 3.5" />
  <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?style=flat-square&logo=mysql" alt="MySQL 8.0" />
  <img src="https://img.shields.io/badge/Redis-7.0-DC382D?style=flat-square&logo=redis" alt="Redis 7.0" />
  <img src="https://img.shields.io/badge/License-Apache_2.0-blue?style=flat-square" alt="License" />
</p>

---

## 目录

- [项目介绍](#项目介绍)
- [当前状态](#当前状态)
- [系统架构](#系统架构)
- [核心业务功能](#核心业务功能)
- [技术选型](#技术选型)
- [项目结构](#项目结构)
- [快速开始与搭建步骤](#快速开始与搭建步骤)
- [自动化测试](#自动化测试)
- [接口文档与错误码规范](#接口文档与错误码规范)
- [数据与隐私](#数据与隐私)
- [项目全景地图](docs/PROJECT_MAP.md)
- [许可证](#许可证)

---

## 项目介绍

**MindForge AI（心铸智聘）** 是**面向求职者个人**的求职工作台：把简历、目标职位、投递进度、面试准备与复盘收进同一个数据闭环里，让上一环节的产出直接作为下一环节的输入。
管理端是这套产品的运营后台（用户、模型配置、Prompt 版本、审计日志、AI 用量与告警），**不是**面向企业的 ATS / HR SaaS。

### 为什么做这个项目
- **上下文碎片化**：简历在文档里改、岗位在表格里跟、面试题和面经散落在笔记软件里，每换一个工具就要重新交代一遍背景。
- **改写不可核对**：通用对话工具给出的简历改写缺少原文对照，容易在不知情的情况下引入不实经历。
- **长任务易断连**：简历深度解析、整套面试出题与复盘报告通常耗时 60s~180s，同步 HTTP 请求容易超时，需要可查询、可取消、刷新页面不丢进度的异步任务机制。

### 谁适合用 / 谁不适合用
| 适合 | 不适合 |
| :--- | :--- |
| 正在集中投递、需要管理多份简历与多个岗位的个人求职者 | 需要多人协作、审批流、候选人库的企业 HR 团队 |
| 想把「简历—JD—面试—复盘」串成闭环的个人用户 | 需要对接外部招聘网站 API 进行批量投递的场景 |
| 愿意对 AI 改写建议做逐条人工确认的用户 | 期望全自动生成经历、无需核对直接投递的用户 |

---

## 当前状态

> 结论先说：**功能闭环已跑通，适合内测或小范围个人部署；尚未达到多实例高可用生产标准。**
> 下表按实际代码状态标注，未验证或缺失的能力不粉饰。

| 维度 | 状态 | 说明 |
| :--- | :--- | :--- |
| 核心业务闭环 | ✅ 可用 | 简历上传/解析/改写、JD 管理、人岗匹配、模拟面试、五维复盘、错题重练、日程与邮件提醒 |
| 双端 RBAC | ✅ 可用 | 60 条权限码（用户端 31 + 管理端 29），接口级 `@PreAuthorize` 校验 |
| 统一异常出口 | ✅ 已加固 | `DataAccessException` 等数据库异常统一转 `50001`，不向前端回显 SQL、表名或堆栈 |
| 异步长任务 | ✅ 可用（单实例） | 事务提交后派发、数据库活跃态唯一索引防并发重复提交、Redis 取消标记、终态条件更新、15 分钟僵尸任务自愈 |
| AI 成本闸门 | ✅ 已加 | 按用户 + 场景 + 自然日的调用配额（聊天 / 解析 / 优化 / 面试 / 薪酬估算），缓存命中不扣；首页支持额度告急提示 |
| 数据库版本管理 | ✅ 已接入 Flyway | `src/main/resources/db/migration/V1__baseline_schema.sql`；`baseline-on-migrate: true` 兼容存量库，使用独立 Hikari 连接池规避 Druid 与 Flyway 11 的 `performance_schema` 权限冲突 |
| 可观测性 | ✅ 已实测 | Actuator + Micrometer Prometheus，独立 `8081` 端口暴露 `health / info / metrics / prometheus`；`/actuator/health` 可返回 db / redis / diskSpace / mail 明细，`/actuator/prometheus` 输出 JVM、线程池、HTTP 与 Spring Security 指标。尚无链路追踪后端与 Grafana 面板 |
| 容器化构建 | ✅ 多阶段源码构建 | `Dockerfile` 已改为 `maven:3.9-eclipse-temurin-21-alpine` 多阶段编译，无需提前 `mvn package`；但 Compose 启动前仍需先构建前端 `dist` 并配置 `.env` |
| 自动化测试 | ✅ 59 个测试类 / 664 用例全绿 | 需本地 MySQL（`mindforge_test`）与 Redis；`mvn test` 实测 664 通过、0 失败。Windows 上若 `@TempDir` 落在不可写的系统临时目录，加 `-DargLine="-Djava.io.tmpdir=<项目>/target/tmp"` |
| 多实例部署 | ❌ 未支持 | SSE 广播器与面试防重入 `inFlightIds` 为 JVM 进程内状态，多副本会丢事件或重复调用模型 |

上线公网或扩容前仍需补齐：多实例会话/事件一致性（如改用 Redis Pub/Sub）、用户自助注销入口、备份与回滚演练。

---

## 系统架构

系统采用业务中枢（Java）与无状态 AI 服务（Python）分层解耦的**单实例**架构：

```text
                                  ┌─────────────────────────────┐
                                  │      MindForge Web (前端)    │
                                  │  apps/user │ apps/admin     │
                                  └──────────────┬──────────────┘
                                                 │ HTTP / REST / SSE
                                  ┌──────────────▼──────────────┐
                                  │   MindForge AI (Java 后端)   │
                                  │   Spring Boot 3.5 / Java 21 │
                                  │  - 领域编排、RBAC 与数据权属  │
                                  │  - 异步长任务与日配额闸门     │
                                  │  - 工具轨迹垂直分表持久化     │
                                  └───────┬──────────────┬──────┘
                                          │              │
                            X-Service-Token        MySQL 8.0 (Flyway)
                            (REST / SSE / 认领)     Redis 7.0 (缓存/限流/Token)
                                          │        LOCAL / MinIO / Aliyun OSS
                                  ┌───────▼──────────────┐
                                  │ AI Service (Python)  │
                                  │ FastAPI / ChromaDB   │
                                  │ - 多格式文档解析与OCR │
                                  │ - Chroma+BM25+RRF/Rerank
                                  │ - Agent 工具循环与SSE │
                                  └──────────────────────┘
```

### 架构取舍与代价

1. **数据权属在 Java，计算推理在 Python**
   - **为什么这么做**：Python 侧保持无状态，不直连核心业务库，也不持有存储持久密钥（读取文件走 Java 下发的预签名/HMAC 临时链接），避免两套语言重复维护一套鉴权与数据模型。
   - **代价**：跨服务多一次 HTTP 序列化与 `X-Service-Token` 维护成本；Python 侧信任上游传来的 `userId` / `knowledgeBaseId`，若 Java 侧越权校验遗漏会直接透传。

2. **长慢任务异步化 + 数据库唯一索引防重**
   - **为什么这么做**：AI 生成/解析耗时长，请求先落 `sys_async_task` 并等事务提交后再丢进 `aiTaskExecutor`，避免异步线程读不到未提交行；并发重复提交靠 `(user_id, task_type, biz_id)` 活跃态唯一索引拦截（捕获 `DuplicateKeyException` 后复用赢家任务），不依赖分布式锁的 TTL 猜测。
   - **代价**：当前 SSE 事件广播器与面试防重入 `inFlightIds` 放在 JVM 内存中，单机够用，但无法直接横向扩容成多实例。

3. **Agent 工具轨迹垂直分表（`chat_message_tool_trace`）**
   - **为什么这么做**：多轮 Agent 调用的入参和返回 JSON 体积较大，将其从 `chat_message` 主表剥离，避免高频拉取普通对话列表时连带读取大字段。
   - **代价**：查看历史工具调用轨迹时需额外查询一次子表；该拆分为基于行存储特性的结构设计，未做分表前后的压测对比。

4. **Flyway 使用独立 Hikari 连接池**
   - **为什么这么做**：Flyway 11 的 MySQL 适配器建连时会探测 `performance_schema.user_variables_by_thread`，普通业务账号通常无该库权限；Druid 会把探测失败的连接标记为 `disabled` 导致启动失败，而给 Flyway 配独立连接池则可忽略该探测异常。
   - **代价**：启动阶段短暂多占用一组数据库连接。

---

## 核心业务功能

### 1. 工作台总览
集中展示在投职位、模拟面试均分、待重练错题、成长曲线与 AI 额度告急提示，提供进入简历、投递与模拟面试的快捷入口。

![工作台总览](docs/screenshots/workspace.webp)

### 2. 简历解析与结构化对照
支持 PDF、DOCX、Markdown 及图片 OCR 解析，原文与结构化字段左右对照；针对目标 JD 给出改写建议与关键词匹配度。所有改写以「建议条目」形式返回，需用户逐条采纳后才写入简历，不自动覆盖原文。

![简历结构化对照](docs/screenshots/resume-structured.webp)

### 3. 目标职位与投递看板
管理「投递中、面试中、已获 Offer、已归档」状态流转，卡片聚合匹配分与关联简历版本；支持从邀约文本/截图中抽取面试时间地点并同步日程与邮件提醒。

![投递看板](docs/screenshots/kanban.webp)

### 4. 模拟面试与复盘报告
基于履历与目标 JD 动态生成面试题，支持多轮追问；结束后生成五维能力评估（技术深度、沟通表达、问题解决、工程规范、岗位契合）与逐题点评，错题可单独重练。

![面试复盘报告](docs/screenshots/interview-report.webp)

---

## 技术选型

### 后端技术（当前仓库）
| 技术 | 版本 | 说明 |
| :--- | :--- | :--- |
| **Java** | OpenJDK 21 LTS | 运行时环境 |
| **Spring Boot** | `3.5.16` | Web、Security、Validation、Mail、Actuator |
| **MyBatis-Plus** | `3.5.16` | 持久层与分页/防全表插件（含 `mybatis-plus-jsqlparser`） |
| **Druid** | `1.2.24` | 业务数据库连接池 |
| **Flyway** | Spring Boot 托管 | 数据库版本迁移（`flyway-core` + `flyway-mysql`） |
| **Micrometer Prometheus** | Spring Boot 托管 | 暴露 `/actuator/prometheus`（独立 `8081` 端口） |
| **MySQL / Redis** | 8.0+ / 7.0+ | 业务数据存储；缓存、滑动窗口限流、Refresh Token 防重放 |
| **OpenHTMLToPDF** | `1.0.10` | 简历服务端导出 PDF（纯 Java，比无头 Chromium 省内存，只支持 CSS 2.1 子集） |
| **文件存储** | LOCAL / MinIO / OSS | 默认 `LOCAL` 本地磁盘，可选 MinIO 或 Aliyun OSS SDK `3.18.5` |

### 前端技术（`mindforge-web`）
| 技术 | 版本 | 说明 |
| :--- | :--- | :--- |
| **Vue / TypeScript** | `3.5.x` / `5.6.x` | 组合式 API + 强类型（与前端 `package.json` 一致） |
| **Vite / pnpm** | `5.4.x` / `12.x` | 构建工具与 workspace 包管理（`pnpm@12.10.1`） |
| **Pinia / Vue Router** | `2.3.x` / `4.6.x` | 状态管理与 History 路由 |
| **Element Plus / ECharts** | `2.14.x` / `6.1.x` | UI 组件与图表可视化 |

### AI 服务技术（`mindforge-ai-service`）
| 技术 | 版本 | 说明 |
| :--- | :--- | :--- |
| **Python / FastAPI** | `3.12+` / `0.142+` | 无状态 ASGI 服务与 SSE 流式转发 |
| **ChromaDB** | `1.5+` | 本地持久化向量库（单 collection + `knowledge_base_id` 元数据过滤） |
| **BM25 + RRF + Rerank** | `rank-bm25` + `jieba` | 内存倒排索引 + RRF（`k=60`）融合；可选调用 DashScope `text-rerank` REST API 精排 |
| **DashScope** | OpenAI 兼容接口 | 文本生成、Embedding 与原生 Rerank API 接入 |

---

## 项目结构

```text
mindforge-ai/
├── src/main/java/com/zest/mindforgeai/
│   ├── client/                  # 调用 Python AI 服务的内部客户端
│   ├── common/                  # 统一响应 Result、错误码字典、配额与配置属性
│   ├── config/                  # 线程池、安全、Redis、异步任务与 SSE 配置
│   ├── controller/              # REST API（admin / internal / user）
│   ├── mapper/                  # MyBatis-Plus Mapper
│   ├── pojo/                    # Entity / DTO / VO
│   ├── security/                # JWT 过滤链、双端 RBAC、滑动窗口限流
│   ├── service/                 # 领域服务与事务编排
│   └── task/                    # 定时任务（Token 清理、僵尸任务自愈、日程提醒）
├── src/main/resources/
│   ├── db/migration/            # Flyway 迁移脚本（V1__baseline_schema.sql 等）
│   └── application*.yml         # 主配置与环境配置
├── src/test/java/               # 自动化测试套件（59 个测试类 / 664 个用例）
├── script/sql/                  # 全量参考 SQL 与早期增量脚本
├── docs/                        # 架构图、全景地图与截图
├── docker-compose.yml           # 全栈 Docker Compose 编排
├── Dockerfile                   # 多阶段源码编译镜像
└── pom.xml                      # Maven 依赖清单
```

---

## 快速开始与搭建步骤

本项目由三个仓库协同，建议放在同一父目录下：

```text
mindforge-workspace/
├── mindforge-ai/            # Java 后端（当前仓库）
├── mindforge-ai-service/    # Python AI 服务
└── mindforge-web/           # Vue 3 双端前端
```

### 1. 环境依赖
- **Java**: JDK 21+
- **Python**: Python 3.12+ 与 `uv`
- **Node.js**: Node 20+ 与 `pnpm`（`12.x`）
- **中间件**: MySQL 8.0+、Redis 7.0+

### 2. 克隆仓库
```bash
git clone https://github.com/SunnyZest/mindforge-ai.git
git clone https://github.com/SunnyZest/mindforge-ai-service.git
git clone https://github.com/SunnyZest/mindforge-web.git
```

### 3. 方案 A：Docker Compose 启动

> ⚠️ **前置条件**：Compose 中 Nginx 挂载的是**前端已构建好的 `dist` 目录**，AI 服务也需要读取 Python 源码目录。首次启动前必须先构建前端并把 `.env` 中的路径指对。

```bash
cd mindforge-ai
cp .env.docker.example .env

# ① 构建前端双端（在 mindforge-web 目录执行）
cd ../mindforge-web && pnpm install && pnpm build && cd ../mindforge-ai

# ② 编辑 .env，确保 USER_DIST_PATH / ADMIN_DIST_PATH / AI_SERVICE_PATH 与密钥均已填写

# ③ 构建并启动（Java 镜像默认多阶段源码编译，无需提前 mvn package）
docker compose up -d --build
```

启动后访问：
- 求职者工作台：`http://localhost/`
- 运营管理后台：`http://localhost/admin/`

### 4. 方案 B：本地开发协同启动

#### 步骤一：数据库与中间件
```bash
# 只需要一个空库；表结构、索引与种子数据由 Flyway 在应用启动时执行 V1 建好
mysql -uroot -p -e "CREATE DATABASE mindforge DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
```
> - 存量库（已经手工建过表）同样可以直接接入：`baseline-on-migrate: true` 会把它记为基线 V1，不重跑建表脚本。
> - **Flyway 是唯一权威来源**（`src/main/resources/db/migration/`）。新增表结构变更请新增 `V2__xxx.sql`，不要改 V1。
> - `script/sql/` 仅保留为历史参考与手工排障快照，**不再要求与 Flyway 同步**；新库直接启动应用由 Flyway 建表即可。

同时确保本地 Redis 已启动（端口与密码见 `application-dev.yml`）。

#### 步骤二：启动 Java 后端（`:8080`，Actuator 在 `:8081`）
```bash
cd mindforge-ai
./mvnw spring-boot:run
```

#### 步骤三：启动 Python AI 服务（`:8000`）
```bash
cd ../mindforge-ai-service
uv sync
cp .env.example .env    # 配置 JAVA_SERVICE_TOKEN 与 DASHSCOPE_API_KEY
uv run uvicorn app.main:app --port 8000 --reload
```

#### 步骤四：启动前端双端
```bash
cd ../mindforge-web
corepack enable pnpm
pnpm install
pnpm dev                # 同时拉起用户端 (:5173) 与管理端 (:5174)
```

### 5. 演示账号
| 端名称 | 访问地址 | 账号 | 默认密码 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| **求职者工作台** | `http://localhost:5173/` | `zhangsan` | `User@2026` | 求职者端核心功能 |
| **运营管理后台** | `http://localhost:5174/admin/` | `admin` | `Admin@2026` | 管理员权限 |

> **安全提示**：上述账号仅用于本地测试，部署到公网前请修改默认密码或禁用。

---

## 自动化测试

```bash
./mvnw test
```

- 外部大模型、邮件发送与对象存储（OSS）在测试中已 Mock，不消耗真实 Token。
- 集成测试会连接**真实的 MySQL（`mindforge_test`）与 Redis**，用于验证事务提交后派发、唯一索引防重、限流计数等并发逻辑；运行前只需创建空库 `mindforge_test`，表结构由 Flyway 在启动时自动建好。
- 当前规模：**59 个测试类、664 个用例**，最近一次完整执行 664 通过 / 0 失败。
- Windows 上如果报 `@TempDir` 相关 `AccessDeniedException`（系统临时目录不可写），加上：
  ```bash
  ./mvnw test -DargLine="-Djava.io.tmpdir=$(pwd)/target/tmp"
  ```

---

## 接口文档与错误码规范

### 1. 在线文档
- **Java 后端 Knife4j**：`http://localhost:8080/doc.html`
- **Java OpenAPI 元数据**：`http://localhost:8080/v3/api-docs`
- **Python AI 服务 Swagger UI**：`http://localhost:8000/docs`

### 2. 统一响应信封
```json
{
  "code": 0,
  "message": "成功",
  "data": { ... },
  "timestamp": 1740000000000
}
```

### 3. 运维端点（Actuator）

管理端点在**独立端口 `8081`**（`management.server.port`），与业务端口 `8080` 分离：

| 端点 | 用途 |
| :--- | :--- |
| `/actuator/health` | 依赖健康状态，含 db / redis / diskSpace / mail 明细；支持 `liveness` / `readiness` 探针 |
| `/actuator/info` | 应用名、描述、Java 版本 |
| `/actuator/metrics` | 指标列表（JSON 形式） |
| `/actuator/prometheus` | Prometheus 抓取格式，含 JVM、线程池、HTTP、Spring Security 指标 |

```bash
curl http://localhost:8081/actuator/health
curl http://localhost:8081/actuator/prometheus
```

> ⚠️ **安全边界**：只暴露上述 4 个端点，`env` / `heapdump` / `configprops` 等一律不开（会泄露环境变量与数据库密码）。
> 安全性依赖「独立端口 + 不映射到公网」：Docker Compose 里后端只 `expose 8080`，Prometheus 需在同一容器网络内抓取。
> 业务端口上的 `/api/actuator/**` 仍走 JWT 鉴权，不会被误放行。

### 4. 核心错误码
| 状态码 | 英文常量 | 默认提示信息 | 说明 |
| :--- | :--- | :--- | :--- |
| **`0`** | `SUCCESS` | 操作成功 | 正常返回 |
| **`40001`** | `PARAM_INVALID` | 参数校验失败 | 入参缺失或格式不合法 |
| **`40003`** | `VERIFICATION_CODE_INVALID` | 验证码不正确或已过期 | 邮箱验证码校验失败 |
| **`40101`** | `UNAUTHORIZED` | 未登录 | 缺少有效 Bearer Token |
| **`40102`** | `TOKEN_EXPIRED` | Token 已过期 | 需用 Refresh Token 换票 |
| **`40301`** | `FORBIDDEN` | 无权限 | RBAC 鉴权未通过 |
| **`40304`** | `CONFIRM_REQUIRED` | 需二次确认 | 高危操作需携带 `X-Confirm-Token` |
| **`40402`** | `RESOURCE_NOT_FOUND` | 资源不存在 | 实体不存在或已删除 |
| **`42901`** | `TOO_MANY_REQUESTS` | 请求过于频繁，请稍后再试 | 触发 Redis 滑动窗口限流或配额上限 |
| **`42902`** | `LOGIN_TOO_MANY_ATTEMPTS` | 登录失败次数过多，账号已临时锁定 | 连续输错 5 次锁定 15 分钟 |
| **`50001`** | `SYSTEM_ERROR` | 系统内部异常 | 未捕获异常或数据库异常统一出口 |
| **`50201`** | `AI_SERVICE_ERROR` | AI 服务异常 | Python 侧处理出错 |
| **`50202`** | `LLM_CALL_FAILED` | 大模型调用失败 | 外部模型 API 限流、超时或鉴权失败 |

---

## 数据与隐私

求职数据包含手机号、邮箱、工作经历等敏感个人信息，下面说明实际处理方式及已知边界：

### 数据流向
1. 简历 / JD 原文存在 MySQL 与对象存储（`LOCAL` / `MinIO` / `OSS`），归 Java 侧管理。
2. 调用 AI 时，Java 仅传递本次任务所需的文本或临时下载链接给 Python；Python 无状态、不直连业务库。
3. 调用外部大模型 API 是数据出域的唯一环节，部署方需在隐私政策中说明。
4. AI 用量（token 数、耗时、场景）记录在 `ai_usage_record`，不存对话原文。

### 已知边界与风险
- **用户自助注销**：⚠️ 目前没有用户自助注销入口，只能由管理员在后台逻辑删除账号。
- **配置隔离**：`application-dev.yml` 仅限本地开发；生产环境必须通过环境变量注入密钥，并关闭 MyBatis-Plus 的 SQL 日志打印（避免参数值落盘）。
- **第三方留存**：外部大模型服务商的数据留存策略不受本项目控制，合规场景需确认其服务协议。

---

## 许可证

本项目基于 [Apache License 2.0](LICENSE) 许可证发布。

> 以仓库根目录的 `LICENSE` 文件为准；README 不再声明其他许可证。
