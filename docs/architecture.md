# AgentFlow 架构设计

> 本文档描述平台自身的内部设计：模块划分、领域模型、流水线编排状态机、Agent 与 LLM 抽象、git/CI 集成与安全边界。

## 1. 总体架构

```mermaid
flowchart TB
    UI["Web 控制台（static 单页）"] -->|REST / 轮询| WEB["web 控制器层"]
    WEB --> PS["PipelineService（运行门面）"]
    WEB --> PRJ["ProjectService"]
    PS --> ORC["PipelineOrchestrator（编排引擎）"]
    ORC --> REG["AgentRegistry（6 个阶段 Agent）"]
    REG --> AG["StageAgent + prompts/*.md"]
    AG --> LLM["ChatModel 适配层"]
    LLM --> P1["OpenAI 兼容（DeepSeek/Qwen/GLM/Kimi/任意网关）"]
    LLM --> P2["Ollama"]
    LLM --> P3["Anthropic"]
    LLM --> P4["Mock（内置模板）"]
    ORC --> WS["WorkspaceFileService（路径校验 + 落盘）"]
    ORC --> GIT["GitService（JGit）"]
    ORC --> LOG["RunLogService（运行日志）"]
    PS --> CI["CiService（本地 mvn test）"]
    PS --> CIT["CiTriggerService（远程 CI 触发）"]
    PS --> DB[("H2 / PostgreSQL<br/>JPA 实体")]
    ORC --> DB
    GIT --> REPO[("data/workspaces/projects/p{id}<br/>git 仓库 + 运行分支")]
    WS --> REPO
    CI --> REPO
```

分层职责：

| 层 | 包 | 职责 |
| --- | --- | --- |
| 接入层 | `web` | REST API、DTO、统一异常映射（400/404/409/502） |
| 应用层 | `pipeline`、`service`、`cicd` | 运行生命周期门面、编排状态机、项目/文件/日志服务、构建与远程 CI |
| 领域层 | `domain`、`agent`、`llm` | 实体与枚举、阶段 Agent 与文件块协议、可插拔大模型抽象 |
| 基础设施 | `git`、`repository`、`config` | JGit 封装、JPA 仓库、配置与线程池 |

---

## 2. 领域模型

```mermaid
erDiagram
    PROJECT ||--o{ PIPELINE_RUN : "has"
    PIPELINE_RUN ||--o{ STAGE_EXECUTION : "has 6 stages"
    PIPELINE_RUN ||--o{ ARTIFACT : "produces"
    PIPELINE_RUN ||--o{ APPROVAL_RECORD : "approvals"
    PIPELINE_RUN ||--o{ RUN_LOG : "logs"
    PIPELINE_RUN ||--o{ CI_BUILD : "builds"
    STAGE_EXECUTION ||--o{ ARTIFACT : "snapshots"

    PROJECT {
        long id PK
        string name UK
        string description
        string techStack
        string repoPath "projects/p{id}"
        string remoteUrl
        string remoteToken
        string defaultBranch
        string ciType "NONE|GITHUB_ACTIONS|GITLAB_CI|JENKINS"
        string ciConfig "JSON"
    }
    PIPELINE_RUN {
        long id PK
        long projectId FK
        string title
        text requirement
        string approvalMode "NONE|KEY_GATES|EVERY_STAGE"
        string branch "agentflow/run-{id}"
        string status "PENDING|RUNNING|WAITING_APPROVAL|COMPLETED|FAILED|CANCELLED"
        string currentStage
        string errorMessage
    }
    STAGE_EXECUTION {
        long id PK
        long runId FK
        string stageCode "六阶段枚举"
        int orderIndex
        string status "PENDING|RUNNING|SUCCEEDED|FAILED"
        int attempt
        string summary
        string commitId
        string feedback "打回意见（返工时注入 Prompt）"
        string errorMessage
    }
    ARTIFACT {
        long id PK
        long runId FK
        long stageId FK
        string stageCode
        string path
        int size
        int attempt
        text content "文件内容快照"
    }
    APPROVAL_RECORD {
        long id PK
        long runId FK
        string stageCode "被审批阶段"
        string nextStage "通过后进入的阶段"
        string decision "APPROVED|REJECTED"
        string comment
    }
    RUN_LOG {
        long id PK
        long runId FK
        string stageCode
        string level "INFO|SUCCESS|WARN|ERROR"
        string message
    }
    CI_BUILD {
        long id PK
        long runId FK
        long projectId FK
        string trigger "LOCAL|GITHUB_ACTIONS|GITLAB_CI|JENKINS"
        string command
        string status "RUNNING|SUCCESS|FAILED|ERROR"
        int exitCode
        text output
    }
```

设计要点：

- 实体之间只用 `xxxId` 外键字段，不使用 JPA 关联/懒加载，避免异步线程与序列化问题
- `StageExecution` 在创建运行时就固定预置 6 条（`orderIndex` = 阶段序号），返工与重试在同一记录上累加 `attempt`
- `Artifact` 按「阶段 + 路径 + attempt」保存内容快照，用于按阶段回看与上下文组装；工作区磁盘文件始终是最终状态
- `pipeline_run_log` 以自增 id 支持 `afterId` 增量拉取，前端轮询实现实时日志

---

## 3. 流水线状态机

```mermaid
stateDiagram-v2
    [*] --> PENDING: 创建运行（切出分支 agentflow/run-{id}）
    PENDING --> RUNNING: 调度器开始执行
    RUNNING --> RUNNING: 阶段成功且无需审批
    RUNNING --> WAITING_APPROVAL: 阶段成功且命中审批门
    WAITING_APPROVAL --> RUNNING: 审批通过（从下一阶段继续）
    WAITING_APPROVAL --> PENDING: 打回重做（重置上一阶段并注入 feedback）
    RUNNING --> COMPLETED: 最后一个阶段（部署上线）成功
    RUNNING --> FAILED: 任一阶段抛异常
    FAILED --> PENDING: 重试失败阶段
    PENDING --> CANCELLED: 取消
    WAITING_APPROVAL --> CANCELLED: 取消
    RUNNING --> CANCELLED: 当前阶段结束后的边界生效
```

### 审批门规则（`ApprovalMode.requiresApproval`）

| 模式 | 架构设计后 | 编码实现后 | 测试验证后 | 其他阶段后 |
| --- | --- | --- | --- | --- |
| `NONE` | - | - | - | - |
| `KEY_GATES`（默认） | 审批 | 审批 | 审批（进入部署前） | - |
| `EVERY_STAGE` | 审批 | 审批 | 审批 | 审批（最后一个阶段除外） |

`WAITING_APPROVAL` 时 `PipelineRun.currentStage` 记录的是**审批通过后将要进入的阶段**，`GET /api/runs/{id}` 会据此推导 `pendingApproval`（被审批阶段、下一阶段、阶段总结）。

### 执行时序（含审批门）

```mermaid
sequenceDiagram
    participant U as 用户 / 控制台
    participant PS as PipelineService
    participant ORC as PipelineOrchestrator
    participant AG as StageAgent
    participant LLM as ChatModel
    participant WS as 工作区 + git

    U->>PS: POST /projects/{id}/runs
    PS->>PS: 校验项目无活跃运行；创建 run + 6 条 stage
    PS->>WS: checkout main → 创建分支 agentflow/run-{id}
    PS->>ORC: start(runId)（异步线程池）
    loop 每个阶段 i
        ORC->>ORC: 锁内：stage=RUNNING, attempt++, run=RUNNING
        ORC->>AG: execute(AgentContext)
        AG->>AG: 组装 system prompt + 上游产物上下文 + 返工意见
        AG->>LLM: chat(messages, metadata.stage)
        LLM-->>AG: 文本（含 FILE 块）
        AG->>AG: FileBlockParser 解析文件与 SUMMARY
        AG-->>ORC: AgentResult(files, summary)
        ORC->>WS: writeAll（路径校验/限额）→ Artifact 快照
        ORC->>WS: git add + commit "[agentflow][STAGE] ..."
        alt 命中审批门
            ORC-->>U: run=WAITING_APPROVAL（轮询可见）
            U->>PS: POST /runs/{id}/approve 或 /reject
            PS->>ORC: approve → schedule(nextIndex) / reject → 重置上一阶段 + schedule(prevIndex)
        end
    end
    ORC-->>U: run=COMPLETED
```

### 并发模型

- 每个 run 一把进程内锁（`runLocks`），**整个执行循环持锁**串行化状态流转；审批/打回/重试只在 `WAITING_APPROVAL` / `FAILED` 等无工作线程的状态下加锁，不会长时间阻塞
- 运行中取消不抢锁：置 `cancelRequests` 标记，工作线程在阶段边界检查后置为 `CANCELLED`
- 同一项目同一时间只允许一个活跃运行（`PipelineService.createRun` 校验），因为项目共享一个 git 工作区
- 线程池：`pipelineExecutor`（编排，core 2 / max 6）、`ciExecutor`（本地构建，core 1 / max 3）

---

## 4. 阶段 Agent 与输出文件协议

### 4.1 角色绑定（`AgentRegistry`）

`StageAgent` 是通用实现，由四要素参数化：阶段枚举、Prompt 资源、兜底文档路径、`ChatModel`。每个阶段一个实例：

| StageCode | Prompt 文件 | 兜底产出 |
| --- | --- | --- |
| `REQUIREMENT_ANALYSIS` | `prompts/requirement-analysis.md` | `docs/01-requirements.md` |
| `ARCHITECTURE_DESIGN` | `prompts/architecture-design.md` | `docs/02-architecture.md` |
| `DETAILED_DESIGN` | `prompts/detailed-design.md` | `docs/03-detailed-design.md` |
| `IMPLEMENTATION` | `prompts/implementation.md` | `docs/04-implementation-notes.md` |
| `TESTING` | `prompts/testing.md` | `docs/05-test-report.md` |
| `DEPLOYMENT` | `prompts/deployment.md` | `docs/06-deployment.md` |

### 4.2 输出文件协议（`FileBlockParser`）

模型回复只能包含文件块（可附总结块），平台解析后逐文件落盘：

```
=== FILE: docs/01-requirements.md ===
<该文件的完整内容>
=== END FILE ===

=== SUMMARY ===
<阶段总结，同时作为审批时的摘要>
```

解析规则：

- 兼容 `<<<FILE: path>>> ... <<<END FILE>>>` 写法；`===` 数量 ≥3 均可
- 自动去除路径首尾反引号/引号与 `./` 前缀
- 若文件内容整体被 ```` ``` ```` 围栏包裹则自动剥离
- 缺少 `=== END FILE ===` 时遇到下一个 `=== FILE:` 或 `=== SUMMARY ===` 自动闭合
- 完全没有 FILE 块时：整段原文写入该阶段的兜底文档路径，并记 WARN 日志（保证流程不中断）

### 4.3 上下文组装（`ContextAssembler`）

- 取当前阶段之前所有已成功阶段的**最新产物快照**（同路径取最大 id，覆盖返工前的旧版本）
- 按阶段设置字符预算并截断：需求 8000、架构 12000、详细设计 12000、实现 20000、测试 8000、部署 6000
- 用户消息结构：项目信息 → 原始需求 → 上游阶段产出（各阶段文件列表 + 内容）→ 返工意见（如有）→ 本阶段指令

### 4.4 落盘安全（`WorkspaceFileService`）

- 拒绝绝对路径（`/`、`C:\`）、`..` 路径穿越、任何 `.git` 目录段
- 解析后再次校验 `target.normalize().startsWith(workspace)`，防止逃逸
- 限额：单阶段 ≤ 200 个文件、单文件 ≤ 512KB、单阶段总量 ≤ 3MB

---

## 5. 可插拔 LLM 适配层

```java
public interface ChatModel {
    String provider();
    String modelName();
    ChatResponse chat(ChatRequest request); // messages + temperature/maxTokens + metadata(stage)
}
```

| 实现 | 协议 | 适用 |
| --- | --- | --- |
| `OpenAiCompatibleChatModel` | `POST {base-url}/chat/completions`，Bearer 鉴权 | OpenAI、DeepSeek、通义千问、智谱、Kimi、任意内网兼容网关 |
| `OllamaChatModel` | `POST {base-url}/api/chat`（stream=false） | 本地 Ollama |
| `AnthropicChatModel` | `POST {base-url}/v1/messages`，`x-api-key` + `anthropic-version` | Claude |
| `MockChatModel` | 按 `metadata.stage` 读取 `mock/{stage}.txt` | 无 Key 演示 / 自动化测试 |

装配逻辑（`LlmConfig`）：

1. 读取 `agentflow.llm.provider` → 匹配 `LlmPreset` 补全默认 `base-url` 与 `model`（用户显式配置优先）
2. `openai-compatible` 归一为 OpenAI 兼容实现；`claude`、`moonshot` 等别名归一
3. 未知 provider 启动即失败并给出支持列表，避免运行期才发现配置错误

细节处理：endpoint 拼接兼容用户直接粘贴完整 `/chat/completions` 路径；HTTP 非 2xx 统一包装 `LlmException`（带状态码与响应片段，截断 500 字符）；连接超时 15s、读超时 `timeout-seconds`；空 `content` 会识别 `refusal` / `finish_reason` 并报错。

---

## 6. Git 工作流（`GitService` / JGit）

| 操作 | JGit 用法 | 调用时机 |
| --- | --- | --- |
| `initRepository` | `Git.init().setInitialBranch(...)` + 写入 user.name/email | 新建本地项目 |
| `cloneRepository` | `Git.cloneRepository()`（可带 token） | 新建项目时提供 remoteUrl |
| `checkout` / `createAndCheckoutBranch` | `git.checkout()`（分支不存在则 `setCreateBranch(true)`） | 创建运行：切回默认分支 → 切出新分支 |
| `commitAll` | `status().isClean()` 为空则跳过；`add(".")` + `add(".").setUpdate(true)` 处理删除；带 author/committer | 每个阶段成功后 |
| `log` | `git.log().add(rev).setMaxCount(n)` | 查询运行分支提交历史 |
| `diff` | `DiffFormatter` + `CanonicalTreeParser`（`ref^{tree}`） | `/git/diff` 接口 |
| `push` | `git.push().setRemote("origin").add(branch)`，`UsernamePasswordCredentialsProvider` | 控制台「推送分支到远程」 |
| `tag` | 附注标签 | 预留（发布打标） |

分支与提交约定：

- 分支：`agentflow/run-{runId}`（每次运行独立）
- 提交：`[agentflow][{STAGE_CODE}] {阶段名} (run #{id}, attempt {n})`
- 作者：`agentflow.git.author-name <author-email>`
- 工作区：`{workspace-root}/projects/p{projectId}`

---

## 7. CI/CD 集成

### 7.1 本地构建（`CiService`）

- 触发：`POST /api/runs/{id}/ci/build`（异步执行，`ciExecutor` 线程池），返回 `RUNNING` 状态的构建记录
- 前置校验：运行不处于 `PENDING/RUNNING`；必要时把工作区切到该运行分支（此时要求项目无其他活跃运行）
- 命令解析：`pom.xml` → `[mvn（或 mvnw）, -B, -ntp, test]`；`build.gradle(.kts)` → `[gradle（或 gradlew）, test]`
- 进程执行：`ProcessBuilder`（参数列表形式，不经过 shell 字符串拼接）；Windows 下非 `.exe` 命令自动包裹 `cmd.exe /c`；`redirectErrorStream(true)`；独立线程读取输出（上限 2MB 采集、400KB 持久化）；`waitFor(timeout)` 超时后 `destroyForcibly`
- 环境注入：`AGENTFLOW_JAVA_HOME` → `JAVA_HOME` + `PATH` 前置
- 结果：`CiBuild{trigger=LOCAL, command, exitCode, status, output, startedAt, finishedAt}`

### 7.2 远程 CI 触发（`CiTriggerService`）

| CiType | 调用 | 认证 |
| --- | --- | --- |
| `GITHUB_ACTIONS` | `POST https://api.github.com/repos/{owner}/{repo}/actions/workflows/{workflow}/dispatches`（body 带 `ref` 与 `inputs.run_id/branch`） | `Bearer token` |
| `GITLAB_CI` | `POST {baseUrl}/api/v4/projects/{projectId}/trigger/pipeline?token=&ref=` | trigger token |
| `JENKINS` | `POST {jobUrl}/build?token=` | build token |

触发结果（成功消息或 HTTP 错误体）同样记录为 `CiBuild`。`ciConfig` 为 JSON，缺失必填字段时在发起请求前即报错。

### 7.3 部署阶段产物

部署上线 Agent 的 Prompt 要求生成：多阶段 `Dockerfile`（非 root 运行 + HEALTHCHECK）、`.dockerignore`、`docker-compose.yml`、`.github/workflows/ci.yml`（checkout → setup-java 17 → `mvn -B verify` → `docker build`）、`docs/06-deployment.md`（环境要求/配置清单/部署与回滚/监控告警/上线检查清单）。

---

## 8. Web API 与前端

- REST 控制器：`MetaController`、`ProjectController`、`RunController`；DTO 为 Java record（`web/Dtos.java`）
- 统一错误：`GlobalExceptionHandler` → `{error, status, timestamp}`；`IllegalArgumentException`→400、`NotFoundException`→404、`IllegalStateException`→409、`GitException`→400、`LlmException`→502
- 前端单页（`static/`）：项目侧栏 + 项目视图（流水线列表/新建运行）+ 运行详情（步骤条、阶段详情、审批横幅、实时日志、产物文件、Git 提交、CI/构建）
- 实时性：1.5s 轮询 `GET /api/runs/{id}` + `GET /logs?afterId=`（增量日志）；仅在运行活跃或构建进行中持续轮询
- 审批输入保护：审批横幅仅在签名（阶段/尝试次数/状态）变化时重绘，避免轮询覆盖用户正在输入的审批意见；提交期间禁用按钮防重复提交

---

## 9. 安全设计

| 风险 | 防护 |
| --- | --- |
| 模型输出恶意路径（`../../`、绝对路径、写 `.git/hooks`） | `WorkspaceFileService.sanitizeRelativePath` + `resolve` 双重校验 |
| 模型输出过大导致磁盘/内存打爆 | 文件数、单文件、单阶段总量、日志长度、模型输出持久化长度均设上限 |
| 命令注入 | 本地构建只执行平台解析出的固定参数列表（`ProcessBuilder(List)`，无 shell 拼接），不接受用户输入的命令字符串 |
| 构建进程挂死 | 超时后 `destroyForcibly` 并记录 `[TIMEOUT]` |
| API Key 泄露 | 只从配置/环境变量读取，`/api/meta` 仅返回是否已配置，不返回明文 |
| 令牌存储 | `remoteToken` / CI token 存于本地数据库且接口只返回 `hasRemoteToken` 布尔值（本地工具定位；生产化建议接入密钥管理） |
| DDL 自动更新 | 仅 `ddl-auto: update`，本地/内网工具场景 |

---

## 10. 技术选型与决策记录（ADR）

| 编号 | 决策 | 备选 | 理由 |
| --- | --- | --- | --- |
| ADR-01 | 自研 Spring Boot 编排引擎（轻量状态机 + 线程池） | Spring AI / LangGraph4j / Temporal | 流程固定为六阶段顺序 + 审批门，自研可控且无额外重依赖；LLM 层保持独立可插拔 |
| ADR-02 | 自研 `ChatModel` 抽象而非直接依赖某家 SDK | Spring AI ChatClient | 各家 OpenAI 兼容端点差异小，直接用 `RestClient` 实现三种协议，依赖更少、切换更快 |
| ADR-03 | 文件块协议（`=== FILE: path ===`）作为 Agent 产出方式 | Function Calling / Tool Use | 不依赖模型的工具调用能力，任何指令遵循模型都可用；解析容错性好 |
| ADR-04 | JGit 管理仓库 | 调系统 git 命令 | 纯 Java、无进程开销、行为一致、易测试（可直接推本地裸仓库验证） |
| ADR-05 | 每次运行独立分支、阶段自动提交 | 只在运行结束提交 | 阶段级粒度可追溯、可回滚、评审友好，返工/重试天然留痕 |
| ADR-06 | 项目级串行运行（活跃运行互斥） | worktree 并行 | MVP 简化；共享工作区下保证正确性，后续可演进 |
| ADR-07 | H2 文件库默认 / PostgreSQL 可切 | 直接 PostgreSQL | 开箱即用零依赖；生产切换只需环境变量 |
| ADR-08 | 内置 Mock 模型与模板 | 仅真实 LLM | 无 Key 可演示、自动化测试不依赖外部服务、CI 可离线验证 |
| ADR-09 | 轮询（1.5s）代替 SSE/WebSocket | SSE | 实现简单、无连接管理问题，单用户控制台场景足够 |

---

## 11. 测试策略

- **单元测试**：解析器、路径安全、Git 服务（真实临时仓库 + 本地裸仓库推送）、OpenAI 兼容客户端（JDK 内置 `HttpServer` 假服务）、CI 进程执行（输出捕获 + 超时强杀）
- **集成测试**（`@SpringBootTest` + H2 内存库 + Mock 模型 + 独立测试工作区）：
  - 全自动六阶段：断言 6 阶段成功、17 个产物、7 次提交（1 初始化 + 6 阶段）、文件落盘、产物内容与日志
  - 审批流程：`WAITING_APPROVAL` 暂停 → 打回（attempt=2）→ 通过 → 第二个审批门 → 通过 → 第三个审批门 → 通过 → `COMPLETED`；断言审批记录 3 通过 + 1 打回
- 集成测试通过 `@DynamicPropertySource` 为每次运行分配独立 `workspace-root`，避免复用上次残留的 git 仓库
