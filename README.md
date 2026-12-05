# MindForge AI（心铸智聘）

<p align="center">
  <strong>基于 Spring Boot 3.5 + Python FastAPI + Vue 3 的 AI 求职闭环工作台</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-21-orange?style=flat-square&logo=openjdk" alt="Java 21" />
  <img src="https://img.shields.io/badge/Spring%20Boot-3.5-brightgreen?style=flat-square&logo=springboot" alt="Spring Boot" />
  <img src="https://img.shields.io/badge/Python-3.12-blue?style=flat-square&logo=python" alt="Python 3.12" />
  <img src="https://img.shields.io/badge/FastAPI-0.142+-009688?style=flat-square&logo=fastapi" alt="FastAPI" />
  <img src="https://img.shields.io/badge/Vue-3.5-4FC08D?style=flat-square&logo=vuedotjs" alt="Vue 3" />
  <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?style=flat-square&logo=mysql" alt="MySQL" />
  <img src="https://img.shields.io/badge/Redis-7.0-DC382D?style=flat-square&logo=redis" alt="Redis" />
  <img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="License" />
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
- [数据与隐私](#数据与隐私)
- [项目全景地图](docs/PROJECT_MAP.md)
- [官方说明与文档规范](#官方说明与文档规范)
- [许可证](#许可证)

---

## 项目介绍

**MindForge AI（心铸智聘）** 是**面向求职者个人**的 AI 求职工作台：把简历、目标职位、投递进度、
面试准备与复盘收敛到同一个数据闭环里，让上一环节的产出直接成为下一环节的输入。
管理端是这套产品的运营后台（用户、模型、Prompt、审计、用量），**不是**面向企业的 ATS / HR SaaS。

### 为什么做这个项目？
在传统的招聘求职生态中，求职者与企业之间普遍存在严重的信息碎片化与流程割裂：
- **数据孤岛与断层**：简历存放在本地文件、岗位 JD 散落在招聘网站、投递进度记录在临时表格、面试邀约沉睡在邮件与聊天记录、面试复盘写在备忘录中。各环节数据互不相通，求职者反复陷入低效的重复录入。
- **简历同质化与事实脱节**：通用优化工具机械套用模板，不仅难以契合现代企业的 ATS（Applicant Tracking System）筛选算法，更缺乏基于候选人真实技能短板的针对性事实强化。
- **面试准备盲目与复盘无闭环**：泛化通用的面试题库无法紧扣候选人的真实履历与目标 JD；面试结束后缺乏量化、多维的能力评估雷达，薄弱项无法实现针对性强化。
- **长耗时 AI 任务体验脆弱**：深度简历优化、岗位契合度分析、定制化面试报告等重算力长任务（60s~180s）在传统同步模式下极易超时断连，亟需可恢复、跨端的异步任务调度中枢。

### 项目核心价值
MindForge AI 将**简历解析优化、职位语义对齐、敏捷投递看板、全真模拟面试与雷达复盘、错题靶向归档、双轨智库**收敛为一个协同中枢，让上一环节的数字化产出无缝转化为下一环节的智能输入，形成持续演进的数据闭环。

### 谁适合用 / 谁不适合用
| 适合 | 不适合 |
| :--- | :--- |
| 正在集中投递、需要管理多份简历与多个岗位的求职者 | 需要多人协作、审批流、候选人库的企业 HR 团队 |
| 想把「简历—JD—面试—复盘」串成闭环的个人用户 | 需要对接外部 ATS / 招聘网站 API 的批量投递场景 |
| 愿意为 AI 改写结果做人工确认的用户 | 期望 AI 全自动生成经历、无需核对直接投递的用户 |

---

## 当前状态

> 结论先说：**功能闭环已跑通，可以内测 / 小范围使用；还不能称为「生产就绪」。**
> 下表按「能不能上线」而不是「功能多不多」来标注，未验证项一律写明未验证。

| 维度 | 状态 | 说明 |
| :--- | :--- | :--- |
| 核心业务闭环 | ✅ 可用 | 简历上传/解析/优化、JD 管理、匹配分析、模拟面试、复盘报告、错题重练、日程提醒 |
| 双端 RBAC | ✅ 可用 | 60 条权限码（用户端 31 + 管理端 29），接口级 `@PreAuthorize` 校验 |
| 统一异常出口 | ✅ 已加固 | SQL / MyBatis / 数据库异常统一转 `50001`，不向前端回显 SQL、表名、堆栈 |
| 异步长任务 | ✅ 可用（单实例） | 事务提交后派发、取消标记、终态条件更新、僵尸任务自愈 |
| AI 成本闸门 | ✅ 已加 | 按用户 + 场景的日配额（聊天 / 解析 / 优化 / 面试 / 薪酬估算），缓存命中不扣 |
| 自动化测试 | ✅ 663 用例全绿 | 需本地 MySQL + Redis；`@TempDir` 用例在受限沙箱下会因系统临时目录不可写而失败，属环境问题 |
| 多实例部署 | ❌ 未支持 | SSE 广播器与面试防重入 `inFlightIds` 是进程内状态，多副本会串不到事件 |
| 数据库版本管理 | ❌ 缺失 | 无 Flyway / Liquibase，靠手工执行增量 SQL |
| 可观测性 | ❌ 缺失 | 无 Actuator / Prometheus / 链路追踪后端，只有日志与 `traceId` |
| 容器化一键启动 | ⚠️ 名不副实 | `Dockerfile` 依赖本地预构建 jar，需先 `mvn package`，不是纯源码一键构建 |

上线前必须先解决：多实例会话一致性、数据库迁移、监控告警、备份与回滚演练。

---

## 系统架构

系统采用业务中枢与计算推理分层解耦的高可用协同架构：

```text
                                  ┌─────────────────────────────┐
                                  │      MindForge Web (前端)    │
                                  │  apps/user │ apps/admin     │
                                  └──────────────┬──────────────┘
                                                 │ HTTP / REST / SSE 流式推流
                                  ┌──────────────▼──────────────┐
                                  │   MindForge AI (Java 后端)   │
                                  │   Spring Boot 3.5 / Java 21 │
                                  │  - 核心领域编排与数据权属   │
                                  │  - 双端统一 RBAC 与安全治理 │
                                  │  - 全局异步长任务调度中枢   │
                                  │  - 工具轨迹垂直分表持久化   │
                                  └───────┬──────────────┬──────┘
                                          │              │
                    服务间安全令牌 (X-Service-Token) MySQL 8.0 关系型数据库
                                          │              Redis 7.0 缓存/限流/令牌防重
                                          │              Aliyun OSS 对象存储
                                  ┌───────▼──────────────┐
                                  │ AI Service (Python)  │
                                  │ FastAPI / ChromaDB   │
                                  │ - 多源多模态异构文档解析│
                                  │ - Dense+BM25+Rerank  │
                                  │ - Agent 工具循环编排 │
                                  │ - 毫秒级真流式推流   │
                                  └──────────────────────┘
```

### 架构设计原则
1. **数据权属在 Java，计算推理在 Python**：Python AI 服务作为无状态计算节点，不直连核心业务数据库、不直接持有存储持久密钥，数据一致性与权限校验统一由 Java 领域层收口。
2. **长慢任务异步解耦**：耗时推理全面交由异步任务执行器（`aiTaskExecutor`）调度，主交互线程非阻塞秒级响应任务句柄，结合 SSE 与轮询双通道推送，前端支持跨端持久化恢复。
3. **工具轨迹垂直分表**：将智能体多轮 Tool 轨迹（`chat_message_tool_trace`）从聊天主表剥离，彻底规避 MySQL InnoDB Off-page 溢出页对高频聊天的性能损耗。

---

## 核心业务功能

### 1. 工作台总览与综合态势
集中展示求职备战综合实力态势、模拟面试均分、已掌握高频考点与待攻克薄弱错题，支持一键召唤求职 Agent 发起全流程智能闭环。

![工作台总览](docs/screenshots/workspace.webp)

### 2. 智能简历解析与深度结构化
支持 PDF、DOCX、Markdown 及图片 OCR 解析，原文与结构化字段左右对照联动；针对目标岗位 JD 提供精准改写建议与 ATS 关键词评分；严格坚持事实基准，不捏造虚假经历。

![简历结构化对照](docs/screenshots/resume-structured.webp)

### 3. 目标职位与敏捷投递看板
全生命周期管理“投递中、面试中、已获 Offer、已归档”推进状态；卡片聚合匹配指数与关联简历版本；从沟通记录与邮件一键抽取面试时间地点，自动同步日程并触发邮件提醒。

![投递看板](docs/screenshots/kanban.webp)

### 4. 全真模拟面试与闭环复盘报告
基于候选人真实履历与目标 JD 动态命题，支持多轮深度追问；结束后自动生成涵盖“技术深度、沟通表达、问题解决、工程规范、岗位契合”五维雷达诊断报告，错题自动沉淀支持单题重练。

![面试复盘报告](docs/screenshots/interview-report.webp)

---

## 技术选型

### 后端技术
| 技术 | 说明 | 官网 / 规范 |
| :--- | :--- | :--- |
| **Java** | 基础运行时环境 | OpenJDK 21 LTS |
| **Spring Boot** | 核心微服务开发框架 | 3.5.x |
| **Spring Security** | 安全鉴权与无状态访问控制 | 6.x |
| **MyBatis-Plus** | 高性能持久层框架 | 3.5.x |
| **Druid** | 数据库连接池与监控 | 1.2.x |
| **MySQL** | 关系型业务数据存储 | 8.0+ |
| **Redis** | 缓存、滑动窗口限流、Token 防重放 | 7.0+ |
| **Aliyun OSS** | 结构化简历与附件对象存储 | 官方 SDK 3.x |
| **Lombok** | 实体模型代码精简工具 | 1.18.x |

### 前端技术
| 技术 | 说明 | 官网 / 规范 |
| :--- | :--- | :--- |
| **Vue.js** | 渐进式前端框架（组合式 API） | 3.5.x |
| **TypeScript** | 强类型契约与静态安全检查 | 5.6.x |
| **Vite** | 极速前端构建引擎 | 5.4.x |
| **Pinia** | 模块化全局状态管理 | 2.3.x |
| **Element Plus** | 企业级 UI 组件库（按需加载） | 2.14.x |
| **ECharts** | 交互式数据可视化图表库 | 6.1.x |

### AI 计算服务技术
| 技术 | 说明 | 官网 / 规范 |
| :--- | :--- | :--- |
| **Python** | 算法服务基础语言环境 | 3.12+ |
| **FastAPI** | 高性能异步 ASGI 微服务框架 | 0.142+ |
| **ChromaDB** | 本地持久化向量数据库 | 1.5+ |
| **Hybrid RAG** | 稠密向量 + BM25 + 交叉语义重排 | 算法自研封装 |
| **DashScope** | 通义千问多模态大模型接入 | 百炼平台 |

---

## 项目结构

```text
mindforge-ai/
├── src/main/java/com/zest/mindforgeai/
│   ├── client/                  # 内部服务客户端（对接 Python AI 推理引擎）
│   ├── common/                  # 全局基础设施（统一响应信封 Result、错误码字典、全局异常处理）
│   ├── config/                  # 核心配置（线程池、安全、Redis、异步任务执行器）
│   ├── controller/              # RESTful API 控制器（admin / internal / user 三层隔离）
│   ├── mapper/                  # MyBatis-Plus 数据访问持久层
│   ├── pojo/                    # 数据契约对象（Entity 实体 / DTO 入参 / VO 出参）
│   ├── security/                # JWT 过滤链、双端 RBAC 鉴权与接口滑动窗口限流
│   ├── service/                 # 核心领域逻辑与事务编排实现
│   └── task/                    # 定时调度任务（数据归档、孤儿任务自愈、超时熔断、日程提醒）
├── src/main/resources/          # 配置文件（application.yml、环境隔离配置与 Mapper XML）
├── src/test/java/               # 完整自动化测试工程套件（663 用例）
├── script/sql/                  # 数据库初始化建表与历史增量迁移 SQL 脚本
│   ├── mindforge-schema.sql     # 数据库全量初始化建表与初始种子数据脚本
│   └── mindforge-增量变更.sql   # 数据库增量版本升级脚本
├── docs/                        # 项目高清架构图与交互插图
├── docker-compose.yml           # 全栈容器化编排文件
└── pom.xml                      # Maven 依赖清单
```

---

## 快速开始与搭建步骤

本项目由三个协同仓库组成，推荐并列放置于同一父目录下以方便协同启动与 Docker Compose 统一构建：

```text
mindforge-workspace/
├── mindforge-ai/            # Java 后端（当前仓库）
├── mindforge-ai-service/    # Python AI 计算服务
└── mindforge-web/           # Vue 3 现代化双端工作台
```

### 1. 开发环境依赖准备
- **Java**: JDK 21+
- **Python**: Python 3.12+ 与包管理器 `uv`
- **Node.js**: Node 20+ 与包管理器 `pnpm`
- **数据库与缓存**: MySQL 8.0+、Redis 7.0+

### 2. 源码拉取
```bash
# 克隆全套项目仓库至同一父目录
git clone https://github.com/SunnyZest/mindforge-ai.git
git clone https://github.com/SunnyZest/mindforge-ai-service.git
git clone https://github.com/SunnyZest/mindforge-web.git
```

### 3. 方案 A：Docker Compose 一键容器化运行（推荐体验）
```bash
cd mindforge-ai
# 复制环境变量配置并填入基本密钥
cp .env.docker.example .env

# 一键拉起数据库、Redis、后端、AI 服务与前端
docker compose up -d --build
```
启动成功后，浏览器直接访问：
- 求职者工作台：`http://localhost/`
- 运营管理后台：`http://localhost/admin/`

---

### 4. 方案 B：本地协同开发启动步骤

#### 步骤一：数据库初始化
```bash
# 登录 MySQL 创建数据库
mysql -uroot -p -e "CREATE DATABASE mindforge DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"

# 导入全量数据表结构与预置种子数据
mysql -uroot -p mindforge < script/sql/mindforge-schema.sql
```

#### 步骤二：启动 Java 后端服务（默认端口 `:8080`）
```bash
cd mindforge-ai
# 配置 src/main/resources/application-dev.yml 中的 MySQL 与 Redis 连接信息
./mvnw spring-boot:run
```

#### 步骤三：启动 Python AI 服务（默认端口 `:8000`）
```bash
cd ../mindforge-ai-service
# 使用 uv 快速同步虚拟环境依赖
uv sync
cp .env.example .env    # 配置 JAVA_SERVICE_TOKEN 与大模型 API KEY
.venv/Scripts/python.exe -m uvicorn app.main:app --port 8000 --reload
```

#### 步骤四：启动前端双端 Web 应用
```bash
cd ../mindforge-web
# 启用 pnpm 并安装依赖
corepack enable pnpm
pnpm install

# 启动双端开发服务器
pnpm dev         # 同时拉起用户端 (:5173) 与管理端 (:5174)
```

---

### 5. 访问入口与演示账号

| 端名称 | 访问地址 | 预设演示账号 | 默认密码 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| **求职者工作台** | `http://localhost:5173/` | `zhangsan` | `User@2026` | 面向求职者，包含简历、职位、面试、知识库等核心功能 |
| **运营管理后台** | `http://localhost:5174/admin/` | `admin` | `Admin@2026` | 具备超级管理员权限，涵盖全站监控、RBAC 配置与模型管理 |

> **安全提示**：上述演示账号仅用于本地测试与功能体验。在部署至公网生产环境前，请务必立即修改默认密码或禁用演示账号。

---

## 自动化测试

项目拥有完备的自动化质量验证门禁，对领域状态流转、安全过滤链与核心 API 契约实施深度覆盖：

```bash
# 执行全量单元测试与集成测试套件（663 个测试用例）
./mvnw test
```

所有外部模型调用、邮件通知与对象存储均进行高仿真无损 Mock，无需消耗真实 Token 即可实现毫秒级快速测试与回归。

集成测试会连**真实的 MySQL（`mindforge_test` 库）与 Redis**，不会 mock 掉它们 ——
这正是能测出「事务提交后才派发」「取消标记」「限流计数」这类并发问题的原因。
跑之前先建库并导入 schema，Redis 用 `application-dev.yml` 里配的端口。

---

## 接口文档与错误码规范

本项目遵循严谨的 RESTful API 规范与统一数据契约，并集成了交互式在线接口文档与开箱即用的错误码字典：

### 1. 在线 API 接口文档
系统内置 OpenAPI 3.0 与 Knife4j 交互式文档调试界面，服务启动后可直接访问：
- **Java 后端 Knife4j 文档**：`http://localhost:8080/doc.html`
- **Java 后端 OpenAPI 规范元数据**：`http://localhost:8080/v3/api-docs`
- **Python AI 服务交互文档**：`http://localhost:8000/docs`（FastAPI Swagger UI）

### 2. 统一响应信封契约
所有 RESTful 接口均返回统一结构体 `Result<T>`，客户端根据 `code` 判定业务状态：

```json
{
  "code": 0,
  "message": "成功",
  "data": { ... },
  "timestamp": 1740000000000
}
```

### 3. 核心业务错误码对照表
错误码采用行业标准的语义化分段编码（前 3 位对齐 HTTP 语义，后 2 位为领域细分业务码）：

| 状态码 | 英文常量 | 默认提示信息 | 应用场景说明 |
| :--- | :--- | :--- | :--- |
| **`0`** | `SUCCESS` | 操作成功 | 业务处理正常并返回数据 |
| **`40001`** | `PARAM_INVALID` | 参数校验失败 | 请求入参缺失、格式不合法或违反校验规则 |
| **`40003`** | `VERIFICATION_CODE_INVALID` | 验证码不正确或已过期 | 登录/重置密码验证码校验未通过 |
| **`40101`** | `UNAUTHORIZED` | 未登录 | 请求头未附带有效 Authorization Bearer Token |
| **`40102`** | `TOKEN_EXPIRED` | Token 已过期 | JWT 凭据过期，需触发无感 Refresh Token 换票 |
| **`40301`** | `FORBIDDEN` | 无权限 | 当前用户角色无权访问该管理端或敏感接口 |
| **`40402`** | `RESOURCE_NOT_FOUND` | 资源不存在 | 查询的文档、简历、职位或面试实体已删除或不存在 |
| **`42901`** | `TOO_MANY_REQUESTS` | 请求过于频繁，请稍后再试 | 触发 Redis 滑动窗口限流防刷保护 |
| **`42902`** | `LOGIN_TOO_MANY_ATTEMPTS` | 登录失败次数过多，账号已临时锁定 | 防爆破安全保护（连续输错 5 次锁定 15 分钟） |
| **`50001`** | `SYSTEM_ERROR` | 系统内部异常 | 未捕获运行时异常或基础设施不可用 |
| **`50201`** | `AI_SERVICE_ERROR` | AI 服务异常 | Python 智能体推理引擎内部处理出错 |
| **`50202`** | `LLM_CALL_FAILED` | 大模型调用失败 | 外部大模型 API 限流、超时或密钥鉴权失败 |

---

## 数据与隐私

求职数据属于高敏感个人信息（简历含手机号、邮箱、住址、工作经历），这一节说明系统实际怎么处理它们，
以及**哪些地方仍然需要用户自己把关**。

### 数据流向
1. 简历 / JD 原文存在 MySQL 与对象存储（OSS / MinIO / 本地），归 Java 侧所有。
2. 调用 AI 时，Java 把**本次任务需要的文本**发给 Python；Python 无状态、不直连业务库。
3. 模型调用可能经过第三方大模型 API —— 这是数据出域的唯一环节，部署方需在隐私政策中写明。
4. AI 用量（token 数、耗时、场景）落 `ai_usage_record`，用于成本核算，不存原文。

### 用户可控的部分
- **删除**：简历、职位、面试、会话、知识库、文档支持删除，进入回收站后可恢复；彻底删除会清理关联数据与对象存储。
- **账号注销**：⚠️ **目前没有用户自助注销入口**，只能由管理员在管理端删除账号（逻辑删除）。这是待补的产品能力，涉及 PII 合规时必须先做。
- **改写不自动生效**：简历优化返回的是「建议条目」，需要用户逐条采纳后才会写入简历，系统不会静默改内容。

### 已知风险（部署方需自行处理）
- 开发配置 `application-dev.yml` 内含真实 OSS / JWT / Redis 凭据，**不要提交到公开仓库**；生产必须用环境变量注入。
- `mybatis-plus.configuration.log-impl` 在默认配置里开着 SQL 打印，生产 profile 应关闭，否则日志会带出参数值。
- 第三方模型服务商的数据留存策略不受本项目控制，涉及合规场景需先确认其 DPA。

---

## 许可证

本项目基于 [MIT License](LICENSE) 许可证发布。
