# AgentFlow · 多 Agent 研发协作平台

把一个需求交给 **6 个阶段 Agent**（需求分析 → 架构设计 → 详细设计 → 编码实现 → 测试验证 → 部署上线），由平台编排引擎驱动、按阶段写入项目 git 仓库并自动提交，关键节点由人审批把关。

- 后端：Java 17 + Spring Boot 3.4 + Spring Data JPA（H2 默认 / PostgreSQL 可切换）+ JGit
- 前端：内置 Web 控制台（原生 JS 单页，无外部 CDN 依赖）
- 大模型：统一 `ChatModel` 抽象，可插拔切换 OpenAI 兼容（DeepSeek / 通义千问 / 智谱 / Kimi / 任意网关）、Ollama、Anthropic、Mock

> 第一次使用？请先看面向新手的 [docs/新手指南.md](docs/新手指南.md)（从启动到跑通第一条流水线的分步说明 + FAQ）。

---

## 快速开始

### 环境要求

- JDK 17+、Maven 3.9+（本工作区 `.tools/` 已内置一套便携的 Temurin JDK 17 与 Maven 3.10，`start.ps1` 会自动使用它们）

### 一键启动

```powershell
# 首次会自动打包，然后启动
.\start.ps1

# 强制重新打包
.\start.ps1 -Build

# 或者直接运行 start.cmd（双击即可，自动绕过 PowerShell 执行策略限制）
.\start.cmd
```

也可以按标准 Maven 方式运行：

```powershell
mvn -B -DskipTests package
java -jar target/agentflow.jar
```

启动后打开 <http://localhost:8080>。

> **当前默认：本机 Ollama 千问模型**。`agentflow.llm.provider=ollama`，指向 `http://127.0.0.1:11434` 的 `qwen3.5:9b`（已配置 `think=false` 关闭思考、`num_ctx=16384` 放大上下文）。启动前确保本机 Ollama 已运行且已拉取该模型。
> 想不依赖模型服务做演示/测试，可设 `AGENTFLOW_LLM_PROVIDER=mock` 切回内置模拟模型（会生成可编译、`mvn test` 能通过的《TaskFlow 任务管理服务》示例项目）。

### 切换 / 接入其它大模型

设置环境变量后重启（或直接修改 `src/main/resources/application.yml` 的 `agentflow.llm.*`）：

| Provider | `AGENTFLOW_LLM_PROVIDER` | 预设 base-url | 默认模型 |
| --- | --- | --- | --- |
| DeepSeek | `deepseek` | `https://api.deepseek.com/v1` | `deepseek-chat` |
| 通义千问（百炼） | `qwen` | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` |
| 智谱 GLM | `zhipu` | `https://open.bigmodel.cn/api/paas/v4` | `glm-4-plus` |
| 月之暗面 Kimi | `kimi` | `https://api.moonshot.cn/v1` | `moonshot-v1-8k` |
| OpenAI / 任意兼容端点 | `openai` | `https://api.openai.com/v1` | `gpt-4o-mini` |
| 本地 Ollama | `ollama` | `http://127.0.0.1:11434` | `qwen3.5:9b`（本项目默认） |
| Anthropic Claude | `anthropic` | `https://api.anthropic.com` | `claude-sonnet-4-5` |

```powershell
$env:AGENTFLOW_LLM_PROVIDER = 'deepseek'
$env:AGENTFLOW_LLM_API_KEY  = 'sk-xxxxxxxx'
# 可选覆盖：$env:AGENTFLOW_LLM_MODEL / $env:AGENTFLOW_LLM_BASE_URL
.\start.ps1
```

> 提示：流水线会一次性生成文档与多文件代码，建议选用上下文窗口较大、代码能力强的模型。
> 模型输出需遵守平台的「文件块协议」（见下文），平台提示词已做约束，主流模型均可遵循。

---

## 使用流程

1. **新建项目**：平台为项目初始化一个本地 git 仓库（或克隆已有远程仓库），默认分支 `main`，仓库位于 `data/workspaces/projects/p{id}`。
2. **新建流水线**：输入需求描述，选择人工审批策略。
3. **Agent 团队开始工作**：为本次运行从 `main` 切出独立分支 `agentflow/run-{id}`，按顺序执行六个阶段：

   | 阶段 | 角色 Agent | 典型产出 |
   | --- | --- | --- |
   | 需求分析 | Requirement Analyst | `docs/01-requirements.md`（FR 编号、MoSCoW 优先级、Given/When/Then 验收标准） |
   | 架构设计 | System Architect | `docs/02-architecture.md`（组件图、数据模型、API 清单、时序图、ADR） |
   | 详细设计 | Technical Designer | `docs/03-detailed-design.md`（类设计、表结构 DDL、错误码、状态机、测试要点） |
   | 编码实现 | Software Engineer | `pom.xml`、`src/main/java/...`、`application.yml` 等完整实现 |
   | 测试验证 | QA Engineer | `src/test/java/...` 测试代码 + `docs/05-test-report.md`（用例清单、覆盖矩阵） |
   | 部署上线 | DevOps Engineer | `Dockerfile`、`docker-compose.yml`、`.github/workflows/ci.yml`、`docs/06-deployment.md` |

   每个阶段：调用模型 → 解析输出文件块 → 写入工作区 → 记录产物快照 → **自动 `git commit`** 到运行分支 → 推送实时日志。
4. **人工审批**（按策略）：在关键节点暂停，控制台可查看阶段总结与产物文件，选择「通过」或填写意见「打回重做」——打回会让该阶段携带修改意见重新执行。
5. **构建与交付**：在「CI / 构建」Tab 触发本地 `mvn test` 构建、触发远程 CI、推送分支到远程仓库。

### 审批策略

| 模式 | 说明 |
| --- | --- |
| `NONE` 全自动 | 不暂停，一口气跑完六个阶段 |
| `KEY_GATES` 关键节点审批（默认） | 架构设计后、编码实现后、测试验证后（进入部署前）暂停等待审批 |
| `EVERY_STAGE` 每阶段审批 | 每个阶段完成后都需审批 |

### 流水线状态机

```
PENDING → RUNNING ⇄ WAITING_APPROVAL → COMPLETED
              ↓            ↓
            FAILED ←───────┘(可重试)      CANCELLED
```

- 失败阶段可在控制台点击「重试失败阶段」
- 运行中取消会在当前阶段结束后的边界生效

---

## Git 工作流

| 项 | 说明 |
| --- | --- |
| 仓库位置 | `data/workspaces/projects/p{id}`（`agentflow.workspace-root` 可配） |
| 运行分支 | 每次运行 `agentflow/run-{id}`，从项目默认分支切出 |
| 阶段提交 | `[agentflow][STAGE_CODE] 阶段名 (run #id, attempt n)`，每次返工/重试追加新提交 |
| 提交身份 | `agentflow.git.author-name / author-email`（默认 `AgentFlow <agentflow@local>`） |
| 查看历史 | 控制台「Git 提交」Tab，或 `GET /api/runs/{id}/git/commits`、`GET /api/runs/{id}/git/diff?from=&to=` |
| 推送远程 | 项目设置里配置 `remoteUrl`（+ 私有仓库 `remoteToken`），控制台点击「推送分支到远程」 |

> 同一项目同一时间只允许一个活跃运行（项目共享一个 git 工作区，避免分支切换互相干扰）。

---

## CI/CD 集成

- **本地构建**：在运行分支的工作区执行 `mvn -B -ntp test`（存在 `mvnw` 时优先用 wrapper；也支持 Gradle 项目），捕获完整输出与退出码并保存为构建记录。
  可通过 `AGENTFLOW_MVN` 指定 Maven 可执行文件，通过 `AGENTFLOW_JAVA_HOME` 注入构建用 JDK。
- **远程 CI 触发**：在项目设置中配置 `ciType` 与 `ciConfig`（JSON）：

| ciType | ciConfig 示例 |
| --- | --- |
| `GITHUB_ACTIONS` | `{"owner":"you","repo":"app","workflow":"ci.yml","ref":"main","token":"ghp_xxx"}` |
| `GITLAB_CI` | `{"baseUrl":"https://gitlab.com","projectId":"123","ref":"main","token":"glptt-xxx"}` |
| `JENKINS` | `{"jobUrl":"https://jenkins.example.com/job/demo","token":"xxx"}` |

- **部署产物**：部署上线阶段 Agent 会自动生成多阶段 `Dockerfile`、`.dockerignore`、`docker-compose.yml`、GitHub Actions `ci.yml` 和部署文档；生成的 CI 配置支持 checkout → setup-java 17 → `mvn verify` → `docker build`。

---

## 配置项

`src/main/resources/application.yml` 中均可通过环境变量覆盖：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `AGENTFLOW_PORT` | `8080` | Web 端口 |
| `AGENTFLOW_WORKSPACE_ROOT` | `./data/workspaces` | 项目管理的工作区根目录 |
| `AGENTFLOW_DB_URL` | `jdbc:h2:file:./data/db/agentflow;AUTO_SERVER=TRUE` | 数据库连接（H2 文件库） |
| `AGENTFLOW_DB_DRIVER` | `org.h2.Driver` | 切换到 PostgreSQL 时改为 `org.postgresql.Driver` |
| `AGENTFLOW_DB_USER` / `AGENTFLOW_DB_PASSWORD` | `sa` / 空 | 数据库账号 |
| `AGENTFLOW_LLM_PROVIDER` | `ollama` | 模型提供方（见上表；设 `mock` 可切回模拟模式） |
| `AGENTFLOW_LLM_BASE_URL` | `http://127.0.0.1:11434` | 模型服务地址 |
| `AGENTFLOW_LLM_API_KEY` | 空 | 模型 API Key（本地 Ollama 不需要） |
| `AGENTFLOW_LLM_MODEL` | `qwen3.5:9b` | 模型名 |
| `AGENTFLOW_LLM_THINK` | `false` | 仅 Ollama：是否开启思考（qwen3.5 等思考型模型建议 `false`） |
| `AGENTFLOW_LLM_NUM_CTX` | `16384` | 仅 Ollama：上下文窗口 token 数（Ollama 默认 4096 偏小） |
| `AGENTFLOW_MVN` | `mvn` | 本地构建用的 Maven 命令/绝对路径 |
| `AGENTFLOW_JAVA_HOME` | 空 | 本地构建时注入的 `JAVA_HOME` |

切换 PostgreSQL 示例：

```powershell
$env:AGENTFLOW_DB_URL    = 'jdbc:postgresql://localhost:5432/agentflow'
$env:AGENTFLOW_DB_DRIVER = 'org.postgresql.Driver'
$env:AGENTFLOW_DB_USER   = 'postgres'
$env:AGENTFLOW_DB_PASSWORD = 'your-password'
.\start.ps1
```

---

## 目录结构

```
.
├── pom.xml
├── start.ps1                       一键启动脚本
├── docs/architecture.md            平台架构设计文档
├── src/main/java/com/agentflow/
│   ├── config/                     平台配置、LLM 配置、线程池
│   ├── domain/                     枚举与 JPA 实体（Project / PipelineRun / StageExecution / Artifact / ApprovalRecord / RunLog / CiBuild）
│   ├── repository/                 Spring Data JPA 仓库
│   ├── llm/                        可插拔 LLM 适配层（ChatModel + OpenAI兼容 / Ollama / Anthropic / Mock）
│   ├── agent/                      阶段 Agent：FileBlockParser / StageAgent / AgentRegistry / ContextAssembler
│   ├── git/                        GitService（JGit：init/clone/branch/commit/log/diff/push/tag）
│   ├── cicd/                       CiService（本地构建）+ CiTriggerService（GitHub/GitLab/Jenkins 触发）
│   ├── pipeline/                   PipelineOrchestrator（编排状态机）+ PipelineService（门面）
│   ├── service/                    ProjectService / WorkspaceFileService / RunLogService
│   └── web/                        REST 控制器、DTO、全局异常处理
├── src/main/resources/
│   ├── application.yml
│   ├── prompts/                    六个阶段的角色 System Prompt（可直接改）
│   ├── mock/                       Mock 模型的内置阶段产出模板
│   └── static/                     Web 控制台（index.html / app.js / style.css）
└── src/test/java/com/agentflow/    单元测试 + 流水线集成测试（23 个用例）
```

---

## API 一览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/meta` | 平台元信息（LLM 装配、阶段、审批模式、工作区） |
| GET / POST | `/api/projects` | 项目列表 / 新建项目（初始化或克隆 git 仓库） |
| GET / PUT | `/api/projects/{id}` | 项目详情 / 更新远程仓库与 CI 设置 |
| GET / POST | `/api/projects/{id}/runs` | 项目运行列表 / 新建并启动流水线 `{title, requirement, approvalMode}` |
| GET | `/api/runs/{id}` | 运行详情（阶段、审批记录、产物、待审批信息、最新构建） |
| GET | `/api/runs/{id}/logs?afterId=` | 增量拉取运行日志 |
| POST | `/api/runs/{id}/approve` / `reject` / `cancel` / `retry` | 审批通过 / 打回重做 / 取消 / 重试失败阶段 |
| GET | `/api/runs/{id}/artifacts`、`/api/artifacts/{artifactId}` | 产物列表 / 产物内容快照 |
| GET | `/api/runs/{id}/files`、`/files/content?path=` | 工作区当前文件列表 / 内容 |
| GET | `/api/runs/{id}/git/commits`、`/git/diff?from=&to=` | 运行分支提交历史 / diff |
| POST | `/api/runs/{id}/push` | 推送运行分支到远程仓库 |
| POST | `/api/runs/{id}/ci/build`、`/ci/trigger` | 运行本地构建 / 触发远程 CI |
| GET | `/api/runs/{id}/ci/builds` | 构建记录列表 |

详细设计与模块说明见 [docs/architecture.md](docs/architecture.md)。

---

## 测试

```powershell
mvn test
```

共 23 个用例，覆盖：

- `FileBlockParserTest`：文件块协议解析（多文件、代码围栏剥离、Windows 换行、容错）
- `WorkspaceFileServiceTest`：路径穿越 / 绝对路径 / `.git` 写入防护
- `GitServiceTest`：init / commit / 分支 / diff / tag / 推送到本地裸仓库
- `OpenAiCompatibleChatModelTest`：请求头与报文、响应解析、HTTP 错误处理（本地假服务器）
- `CiServiceTest`：构建命令解析、输出捕获、超时强杀
- `PipelineFlowIntegrationTest`：全自动六阶段流水线（文件写入、7 次 git 提交、产物、日志）+ 审批门 / 打回重做 / 多轮审批完整流程

---

## 扩展指南

| 想改什么 | 改哪里 |
| --- | --- |
| 某阶段的角色设定、产出结构要求 | `src/main/resources/prompts/*.md`（改完即生效，无需改代码） |
| 新增/替换阶段 Agent | `agent/StageAgent.java`、`agent/AgentRegistry.java` |
| 增加 LLM 提供方 | 实现 `llm/ChatModel`，在 `llm/LlmConfig` 注册，`llm/LlmPreset` 加预设 |
| 调整审批门规则 | `domain/ApprovalMode.requiresApproval` |
| 调整上下文预算 / 截断 | `agent/ContextAssembler` |
| 调整输出文件协议 | `agent/FileBlockParser` + `StageAgent.OUTPUT_PROTOCOL` |
| 更换前端 | `src/main/resources/static/`（所有能力都通过 REST API 暴露） |
| 改构建命令 | `cicd/CiService.resolveBuildCommand` |

---

## 已知限制与后续演进

- **共享工作区**：同一项目串行运行（已做互斥校验）；多运行并行可演进为 `git worktree` 隔离
- **令牌存储**：远程仓库令牌 / CI token 保存在本地数据库（本地工具定位），生产化建议接入密钥管理
- **单实例**：编排锁在进程内，水平扩展需引入分布式锁与任务队列
- **运行中取消**：在阶段边界生效（当前阶段执行完毕后停止）
- **生成代码质量**：取决于所选大模型能力；建议在审批门认真查看产物，必要时打回重做
