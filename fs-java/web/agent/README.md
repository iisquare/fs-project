# agent(智能体)

智能体应用、模型对话、知识库、插件管理（工具、技能、MCP）。

## 功能模块

### 智能体

- 应用管理：配置客户端、系统提示词、温度（生成多样性）、最大生成数量、自定义参数、授权角色。
- 应用按登录身份与角色过滤：仅返回当前用户角色可见且启用的应用。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/agent/list` | 应用列表 | `agent:agent:` |
| POST `/agent/save` | 新增或修改应用 | `agent:agent:add` / `agent:agent:modify` |
| POST `/agent/delete` | 删除应用 | `agent:agent:delete` |
| POST `/agent/config` | 状态下拉数据 | `agent:agent:` |

### 智能体编排（agentic）

- 应用管理：维护编排应用（名称、应用类型、标签、排序、状态、描述），并进入编排画布。
- 新增与修改都在编排画布内完成，列表页只做跳转、查看、发布与删除。
- 内容分两条线：**保存**得到草稿（`content`），只用于设计器调试运行；**发布**把当时的草稿固化为
  发布内容（`published_content`）并递增发布版本，外部调用只读取发布内容，草稿改动不影响线上。
- 未发布的编排调用 `invoke` 会被拒绝。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/agentic/list` | 编排列表（不返回画布内容） | `agent:agentic:` |
| POST `/agentic/info` | 编排详情（含草稿内容与发布状态） | `agent:agentic:` |
| POST `/agentic/save` | 保存草稿（设计器新增与修改） | `agent:agentic:add` / `agent:agentic:modify` |
| POST `/agentic/publish` | 发布：草稿固化为发布内容，版本号递增 | `agent:agentic:add` / `agent:agentic:modify` |
| POST `/agentic/delete` | 删除编排（含发布内容） | `agent:agentic:delete` |
| POST `/agentic/config` | 状态下拉、排序数据（应用类型由前端字典定义） | `agent:agentic:` |
| POST `/agentic/run` | 调试运行：使用草稿内容 | `agent:agentic:` |
| POST `/agentic/invoke` | 外部调用入口：只读取已发布内容 | `agent:agentic:` |

`run` 执行**草稿内容**并返回运行结果（回复内容、各节点输出、逐节点执行步骤），`invoke` 执行**发布内容**
并返回同样的结构，两者都会写入运行日志（`fs_agent_agentic_log`）。

### 编排调度（AgenticRunner）

独立沙箱控制面、实例交互程序、运行镜像和本地 Kubernetes 部署已迁移到
[`fs-golang/fs-sandbox`](../../../fs-golang/fs-sandbox/README.md)。本模块保留
`sandbox_exec`、共享技能 function tool 调用和网页对话个人空间所需的 Java 调用适配。

`fs.agent.sandbox.enabled` 是沙箱总开关，默认关闭。关闭时不向模型注册
`sandbox_exec` / 共享技能工具，沙箱相关操作统一返回业务码 `9503`（沙箱功能暂不可用），
模型若仍发起已配置的沙箱命令或共享技能调用，也会收到同一业务结果而不是工具异常；
流程对话页同步隐藏个人空间、重启沙箱与共享技能入口。共享技能等管理菜单和管理配置
仍保持可见；修改配置后需重启 agent 服务。公共默认项集中在 `application.yml`，
各环境 profile 只覆盖控制令牌、文件服务地址等环境差异。

沙箱命令和共享技能均为 LLM 节点级独立开关。管理端在“共享技能空间”安装技能后，
安装动作会固定版本，并立即调用 Control 将技能解压到全局共享卷的 `{技能名称}` 目录；
同名目录会先完整准备到临时目录，再原子替换旧目录。
用户 runtime 只按角色和安装记录挂载，不探测或自动升级版本，也不在每个 Pod 重复下载和解压。
流程节点不再维护技能清单。开启共享技能后，会像 Bot 客户端的 `local_skill`
一样暴露一个独立 function tool，支持 `list / files / read / invoke`，读取说明和执行
技能入口都不依赖 `sandbox_exec`。技能名称、文件清单和 `SKILL.md` 不自动写入 system prompt，
只在模型调用技能工具时按需返回。网页对话通过 `@skill:技能名称` 提示模型使用当前用户有权访问的
共享技能，并可手动重启用户 runtime 使最新角色和版本立即生效。个人空间文件管理仅对
网页端智能体对话开放，Bot 客户端不提供该入口。

- 代码结构：`AgenticRunner` 只做调度（画布解析、执行顺序、步骤日志、分支走向、错误中断、结果组装），
  节点实现按类型拆到 `com.iisquare.fs.web.agent.runner` 包下（`XxxNodeHandler`，实现 `AgenticNodeHandler`）；
  共用能力放在 `com.iisquare.fs.web.agent.core`：
  `AgenticNodeContext`（节点上下文：配置、入参、上游输出、会话变量、历史对话、变量解析、模型与工具调用）、
  `AgenticRuntime`（变量解析、模型网关、工具调用、记忆窗口等运行时能力）、
  `AgenticScheduler`（容器节点执行内部子图的调度接口，由 AgenticRunner 实现）。
  新增节点类型只需加一个 `@Service` 实现类，无需改动调度器；
- ReAct 工具（大语言模型可调用的能力）按类型拆分到 `com.iisquare.fs.web.agent.react` 包：
  `AgenticTool`（接口，含 function 定义的通用组装）、`AgenticToolService`（按 kind 注册与分派）、
  `MethodTool`（工具方法，外部调用）、`KnowledgeTool`（知识库）、`ThemeTool`（数据主题）、
  `AgenticInvokeTool`（编排应用）；新增工具类型只需加一个实现类；
- 按连线从开始节点推导执行顺序（条件分支按命中的 case 只走对应的边），逐节点执行并记录步骤明细；
- 变量引用统一为 `{{#节点标识.变量名#}}`：整串就是一个引用时返回原始值（保留对象/数组），
  否则按文本替换，因此「固定字符串 + 变量」可以混排（工具执行变量、模板、提示词都是同一套规则）；
  设计器里所有变量字段都按这套规范写入（下拉选择与手工输入的 `sys.xxx` / `conversation.xxx` 都写成占位符），
  「变量赋值」的目标变量同样按引用定位：`{{#容器标识.变量名#}}` 写回对应容器的作用域（嵌套容器里的同名变量也能区分）、
  `{{#conversation.变量名#}}` 写会话变量；运行时兼容历史数据里直接存的裸取值（容器作用域键、会话变量名）；
- 系统变量（`{{#sys.xxx#}}`，由运行上下文注入，一次运行内保持不变）：`sys.appId` 应用标识、
  `sys.userId` / `sys.userName` 调用人、`sys.conversationId` 会话标识、
  `sys.datetime` 当前时间（东八区，`yyyy-MM-dd HH:mm:ss`）、`sys.date` 当前日期（东八区，`yyyy-MM-dd`）；
  用户输入与用户文件属于开始节点自身，直接引用开始节点的 `query` / `files` 输出，不在系统变量里重复；
- 已支持节点：`Start`（入参）、`End`（回复内容与输出变量）、`Template`、`HTTP`、
  `LLM`（模型网关 `/v1/chat/completions`，地址取 `rpc.lm.rest`；网页运行使用服务级 `fs.agent.token`，
  外部调用同样只使用 `fs.agent.token` 访问 LM，外部身份由 agent API Key 管理）、
  `VariableAggregator`（分组聚合）、`VariableAssigner`（会话变量赋值）、`SwitchCase`（条件分支）；
  其它节点类型会返回「节点类型暂未支持」并中断执行，日志里会标明失败节点。
- 大语言模型节点支持流式输出：`/agentic/runStream`（SSE）逐段推送模型增量，事件为
  `{ type: delta|step|done|error, data }`：`delta.data` 为 `{ nodeId, content, reasoning }`；
  `step.data` 为节点执行进度 `{ id, name, type, status, duration, state }`（`state` 取 running / success / failed，
  容器内节点还带 `container` 与 `iteration`），设计器据此把流程图上的节点与连线按「执行中蓝、成功绿、失败红」实时着色，
  跑完不再整体回放，只定位失败节点；子编排（编排工具）执行时同样不下发外层步骤事件；
  非流式入口（`/run`、`/invoke`、工具调用）仍走一次性返回；
- 大语言模型节点的工具清单支持五种能力（`tools[].kind`）：
  `method` 工具方法（含参数级执行变量绑定）、`knowledge` 知识库（模型给 query，节点召回后回填）、
  `agentic` 编排应用（模型给 query，作为开始节点入参调用另一个编排的发布内容，子编排不写会话与日志）、
  `theme` 数据主题（对应 /bi/data/theme 的主题：不带 sql 返回主题数据字典——数据集与字段、关联关系，
  带 sql 则按主题范围内已发布数据集执行查询，只返回运行期结果列与数据行，不再重复携带数据字典；
  查询会带上主题标识，供 BI 侧记录数据主题查询日志；
  只取数据字典（不带 sql）属于元数据读取，不写查询日志）；
  `ontology` 知识图谱（KG 模块，每个本体定义一个工具：支持实体检索与两点路径推理，
  本体内声明的实体类型作为参数枚举暴露给模型）；
  知识库与编排工具的参数固定为 `query`，数据主题工具的参数为 `sql` / `limit`（均选填）；
  函数名统一归一为 `[0-9a-zA-Z_-]`，同一份清单内重名按序加后缀；
  工具方法与编排应用在常驻工具说明中附加当前业务描述，知识库、数据主题、知识图谱只下发固定功能模板，
  它们的描述在真正调用后随工具结果返回；发布时校验目标存在、启用，编排工具还必须已发布；
- 大语言模型节点的调度策略（`agentStrategy`）：
  `none` 不带工具、单次模型调用；`functionCalling` 携带工具、**只执行一轮**（模型给出的工具调用执行后即返回该轮输出）；
  `react` 循环迭代（工具结果回填上下文继续推理，直到模型给出非工具调用的回复），
  轮次上限取节点配置的 `maxIterations`，跑满上限仍在请求工具时按节点异常处理；
  每轮的模型输出与该轮工具调用记录在节点输出的 `rounds` 里，调试面板与运行日志按调用链展示；
- 模型回复直接支持 Markdown 图文混排：正文照常写结论与统计口径，需要图表时插入
  `echarts` 代码块（围栏标记为 `` ```echarts ``）。每个代码块内是一个完整 JSON 对象，
  可直接作为 ECharts 5 的 `option` 传给 `setOption`，支持 bar、line、pie、scatter、gauge、radar 等标准图表；
  一条回复可包含多个 echarts 代码块，前端 Markdown 只读渲染器会在原位置把代码块替换成图表，因此正文与图表自然交错；
  图表配置会随回复正文一起保存，历史消息打开后重新解析渲染；构建模型上下文时直接使用消息原文，
  已包含的 echarts 代码块也会按普通历史内容交给模型；
  图表需要由模型根据用户问题和可用数据生成，可在系统提示词或用户输入中说明图表要求并提供输出示例；
- 运行日志记录：编排、来源（draft/published）、版本、状态、耗时、入参、输出（含回复内容）、
  逐节点步骤与失败原因、来源 IP；运行日志入口在「流程管理」列表页（按编排标识带 `agenticId` 打开日志页），
  「对话历史」里每条助手回复也可展开对应的完整执行过程。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/agentic/run` | 调试运行（草稿内容），返回结果并写日志 | `agent:agentic:` |
| POST `/agentic/invoke` | 外部调用（发布内容）；`stream=false/缺省` 返回 JSON，`stream=true` 返回 SSE | `agent:agentic:` / `x-api-key` |
| POST `/agentic/authorized` | 用户对话页可用的编排应用：已发布 + 状态启用 + 授权角色命中当前用户 | `agent:agentic:` |
| POST `/agentic/logList`、`/agentic/logInfo` | 运行日志列表、详情（含步骤） | `agent:agentic:` |
| POST `/agentic/logDelete` | 删除运行日志 | `agent:agentic:delete` |
| POST `/agentic/chatList`、`/agentic/chatInfo` | 对话历史列表、详情（消息 + 每轮运行记录） | `agent:agentic:` |
| POST `/agentic/chatDelete` | 删除会话（连同消息与运行日志） | `agent:agentic:delete` |
| POST `/agentic/chatFeedback` | 消息反馈：点赞/点踩（可附标签与说明），再次提交同一情绪表示取消 | `agent:agentic:` |
| POST `/agentic/statistic` | 流程统计：会话数量与对话轮次时间轴、流程 / API Key / 用户排名 | `agent:agentic:` |
| POST `/apiKey/list`、`/apiKey/config` | Agent API Key 列表、状态下拉与排序 | `agent:apiKey:` |
| POST `/apiKey/save` | 新增或修改 Agent API Key | `agent:apiKey:add` / `agent:apiKey:modify` |
| POST `/apiKey/delete` | 删除 Agent API Key | `agent:apiKey:delete` |

完整的外部对接说明见 [`docs/agent-orchestration-api.md`](../../docs/agent-orchestration-api.md)。

#### API Key 外部调用

`/agentic/invoke` 支持外部系统使用 agent 自有 API Key 调用；请求体 `stream=true` 时返回 SSE：

```http
POST /agentic/invoke
x-api-key: <Agent API Key>
x-auth-token: <member 会话，可选>
x-external-user-id: <外部系统终端用户标识，可选>
x-trace-id: <调用链追踪标识，可选>
Content-Type: application/json

{"id": 123, "inputs": {"query": "你好"}}
```

- agent 自有 `fs_agent_api_key` 管理外部系统 Key，Secret 与 LM 授权密钥一致，可在列表中查看和复制，
  编辑时留空会自动生成新密钥；
- API Key 的 `agenticIds` 可留空；留空表示授权全部流程，配置后不在范围内的流程直接拒绝；
- API Key 调用携带有效 `x-auth-token` 时，生效用户切换为会话用户，
  积分、限流、会话、运行日志与编排授权角色都按该用户处理；未携带时归 API Key 所属用户；
- 编排运行中的所有 LM 调用只使用 `fs.agent.token`，不再向 LM 传外部 API Key 或 `x-proxy-key`；
  允许用户代理时透传 `x-auth-token` 与 `x-trace-id`；
- agent API Key 和用户会话都不写入会话正文或 LM 用量请求头；无密钥的网页调用继续使用
  `fs.agent.token` 和成员会话；
- 运行日志保存 Agent API Key ID、`callerType`、`userProxy`、`externalUserId` 和 `traceId`；
  名称与属主在列表/详情查询时按 `apiKeyId` 批量填充，`createdUid` 始终是最终生效用户。
- `x-external-user-id` 只用于审计，不参与鉴权、积分或会话归属；没有会员会话时，会话仍归属
  Agent API Key 所属用户。需要区分外部终端用户时应为每个系统签发独立 API Key，或同时传会员会话。
- agent 生成或透传 `x-trace-id` 并写入运行日志，同时传给 LM；LM 用量写入同一个 `traceId`，
  因此一个流程内多次模型调用可按追踪标识精确关联。
#### 流程统计

- 会话数量取会话表（按创建时间）、对话轮次取运行日志（一轮对话一条），两侧共用
  「流程 + API Key + 用户 + 对话类型 + 对话状态」条件，两张时间轴看的是同一批对话；
- 入参：`beginTime` / `endTime`（毫秒，默认近一周）、`agenticId`、`apiKeyId`、`uid`、
  `type`（draft 调试运行 / published 发布应用）、
  `callerType`（session 登录会话 / api_key / user_proxy）、
  `deleted`（only 已删除 / without 未删除 / 空 全部）、
  `status`（success 成功 / failed 失败 / 空 全部，按执行状态筛选）、
  `aggregation`（hour / day / week / month，默认 day，周取周一、小时取整点，按东八区切分）；
- 时间切分固定用东八区（与 `sys.datetime` 同一口径），服务所在时区（容器常见为 UTC）不影响分桶；
  周桶的键是周号（`2026-W39`），天/小时/月的键分别是 `2026-09-28` / `2026-09-28 10:00` / `2026-09`；
  区间内的空桶会补齐 0，趋势图不会因为没数据的时段而断线；
- 区间上限：整体 1 年，按小时 31 天（745 个桶）——明细是全量取回在内存里聚合的，超限返回 `1002`；
- 执行状态：轮次看运行日志自身的状态（1 成功 / 2 失败），会话看它自己的轮次——
  有一轮失败即为失败，全成功才算成功；会话状态由轮次推导，所以状态筛选不落到 SQL
  （先取回全量轮次再在内存里筛），筛选只影响统计结果，不影响会话状态的判定；
- 返回：`summary`（会话数量、对话轮次、参与用户、覆盖流程、覆盖 API Key、成功率、平均耗时）、
  `timeline`（每个时间桶的会话数量 / 对话轮次 / 参与用户 / 覆盖流程 / 使用 API Key / 成功失败轮次 / 成功失败会话，键升序）、
  `types`（按对话类型的会话数量与对话轮次）、
  `statuses`（执行状态分布：成功 / 失败的会话数量与对话轮次，
  **不含执行状态筛选**——先记分布再按筛选决定算不算数，筛「失败」时也能看到两边的盘面）、
  `flows`（流程排名：会话数量、对话轮次、参与用户、成功率、平均耗时、最近对话）、
  `apiKeys`（API Key 排名：会话数量、对话轮次、代理轮次、参与用户、覆盖流程、成功率、平均耗时、最近调用）、
  `users`（用户排名：会话数量、对话轮次、覆盖流程、成功率、最近对话）；
- 排名按会话数量降序、轮次数量次之；明细经 MyBatis（`AgenticStatisticMapper`）按条件取回，
  只取聚合需要的列（不读标题、入参、输出、步骤等大字段），分桶、排名与去重都在服务层内存里完成
  ——与 lm 的用量统计同一套做法：SQL 不写数据库方言的日期函数，也不必为每种条件组合各写一条查询。

多轮对话：`run` / `invoke` 支持传 `chatId`（0 或空表示新建），会话落在 `fs_agent_agentic_chat` 与
`fs_agent_agentic_dialog`，类型区分 `published`（发布应用）与 `draft`（调试运行），且只能续写
「同一编排 + 同一类型 + 同一用户」的会话；历史消息作为模型上下文传给大模型节点，
返回结果里回带 `chatId`，下次带同一 `chatId` 即可继续对话。运行日志带 `chatId`，按会话可回看每轮的节点与工具明细。
`run` / `invoke` 还会回带本轮消息标识 `questionId` / `answerId` / `leafId`，调试面板可据此对回复直接反馈。
`chatInfo` 的消息里会带上本轮的运行日志标识 `logId`（按日志输出里的 `answerId` 关联），
前端据此按需拉取该轮的完整节点与工具调用过程（`logInfo`），用于定位与追踪问题。

#### 对话分支（编辑提问 / 重新生成）

消息按 `parent_id` 组成一棵消息树：`0` 表示分支起点，其余指向上一轮消息；会话的 `leaf_id` 记录当前分支尾，
模型上下文按 `leaf_id` 沿 `parent_id` 回溯取（`chatInfo` 会返回每条消息的 `parentId` 与会话的 `leafId`，
前端据此还原消息树并做分支切换）。两个可选入参驱动分支：

| 入参 | 取值 | 说明 |
| --- | --- | --- |
| `parentId` | 整数，可不传 | 从哪条消息往下续写；不传表示接在会话当前分支尾，显式传 0 表示从会话起点新起分支（编辑第一条提问重新发送） |
| `reuseQuestion` | true / false，默认 false | 重新生成：不重复落用户消息，只在 `parentId` 指向的用户消息下新增一条助手回复 |

编辑提问时带 `parentId = 被编辑消息的 parentId`（普通提问，落用户消息 + 助手回复）；
重新生成时带 `parentId = 被重新生成的助手回复对应的用户消息 id` 与 `reuseQuestion = true`。
两种方式都会新起分支并更新会话的 `leafId`，原分支的消息与运行日志都保留。

### 授权角色

- 编排应用带授权角色字段 `roleIds`（`fs_agent_agentic.role_ids`，逗号分隔存储，设计器画布属性里维护）；
  **为空表示所有登录用户可用**，配置后要求调用人的角色与之有交集；
  列表接口会按 `roleIds` 填充 `roles`（角色 `id` 与 `name`），前端列表页展示授权角色列，未配置时展示「全部用户」；
- 生效范围：`/agentic/invoke`（外部调用）与 `/agentic/run`（调试运行）都会先校验，未命中返回 `9403` 无权限；
  `/agentic/authorized` 同样按该规则筛选，用户对话页只列出可用的已发布应用；
- 运行日志与对话历史为**标记删除**（会话、消息、运行日志记 `deleted_time` / `deleted_uid`，不物理删除；
  会话列表支持按删除状态筛选：不传或 0 只看未删除、1 只看已删除、-1 全部），
  运行日志的编排名称不再冗余存库，返回时按 `agenticId` 关联填充。

### 记忆（多轮上下文）

记忆按「节点自身的配置」逐节点生效：节点之间不共享历史、也不互相读取对方的输入输出；需要上游数据时一律用
`{{#节点标识.变量名#}}` 显式引用。

节点配置 `memory` 的四个字段（`fs_agent_agentic_dialog` 里每轮存一条用户消息与一条助手回复，记忆从这里取）：

| 字段 | 取值 | 说明 |
| --- | --- | --- |
| `enabled` | true / false | 是否启用记忆；关闭即不带任何历史 |
| `scope` | `conversation`（默认）/ `user` | 记忆范围：完整对话 / 仅用户提问 |
| `window` | 整数（默认 10） | 记忆窗口，按「轮」计 |
| `toolchain` | true / false | 仅 `conversation` 有效：历史轮次里的工具调用（参数 + 返回结果）一并加入上下文 |

- `conversation`：取最近 `window` 轮，一轮 = 用户消息 + 助手回复（即最近 `window × 2` 条）；
  开启 `toolchain` 时，带工具调用的助手回复会还原成 `assistant(tool_calls)` + `tool(返回结果)` 的消息序列，
  工具返回内容按其原始 JSON 文本给出，失败时给出失败原因（便于模型下一轮自行修正参数）；
- `user`：只取最近 `window` 条用户提问，适合只需理解「用户问了什么」的节点；
- 未配置 `memory` 字段的模型节点不带历史（不产生隐式上下文）；上下文不做长度截断，记忆窗口是唯一口径；
- 各节点默认值：大语言模型 = 完整对话（`conversation`，窗口 10）；问题分类器、参数提取器 = 仅用户提问（`user`，窗口 10）。
- 兼容：老数据没有 `scope` 字段时按 `conversation` 处理（保持升级前的行为），设计器属性面板会补上默认值。

入参校验：开始节点里声明为必填的自定义参数若未传值，`run` / `invoke` 返回 `1004` 与缺失参数名。
校验只在新建会话时执行（`chatId` 为空或会话不存在），继续对话的入参已随会话带入，不再重复要求。

工具调用：大模型节点按 `function calling` 循环执行配置的工具方法（发布内容用方法快照，草稿运行按工具标识实时解析），
被「执行变量」手工指定的参数不再暴露给模型、调用时以绑定值覆盖；每次工具调用的方法名、参数、返回结果与耗时都记在步骤的
`calls` 里，设计器调试面板与运行日志详情可直接查看。

### 模型对话

- 模型调试：临时指定模型、系统提示词、温度、最大生成数量与自定义参数。
- 模型对话：以智能体应用为入口，按应用参数拼装请求并流式返回。
- 模型对比：同一问题并行请求多个模型，便于对比输出。
  一个模型一条流，页面的顺序是「先建档、再发流」：点「发送」调 `/compare/runCreate` 建一条运行记录，
  把记录标识随每条流带下去（`/compare/stream` 的 `runId` 与页面本地键 `key`），
  输出由服务端在流收尾时写入调用明细（每写完一条重算批次摘要：0-进行中，1-全部完成，2-存在失败或中断）。
  留档不依赖调用方：切页面、刷新、断网只会中断接收，已收到的增量照样按「中断」入档，
  所以历史里不会留下一轮「调了半天什么都没记下」的空白。
  模型陷入死循环时输出会一直续下去（网关的读超时是「相邻两次读取」的间隔，拦不住它），
  所以服务端自己设了上限：`fs.agent.compare.maxContentLength`（单个模型输出上限，字符）与
  `fs.agent.compare.maxDuration`（单个模型运行时长上限，毫秒），越过即主动中断并记为「中断」。
  页面之外还有 `/compare/runStop`：断掉某一轮还在跑的流，并把始终没回来的模型补成「中断」——
  服务端重启后残留的「进行中」也靠它收口（否则那条记录会永远停在「进行中」）。

对话请求经模型网关 `/v1/chat/completions` 转发（`rpc.lm.rest`），
鉴权、限流、敏感词检测、调用日志与积分由网关统一处理。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/chat/demo` | 模型调试（SSE） | `agent:chat:demo` |
| POST `/chat/dialog` | 模型对话（SSE） | `agent:chat:dialog` |
| POST `/compare/models`、`/compare/statistic` | 模型对比：可调试的模型清单、对比统计 | `agent:compare:` |
| POST `/compare/stream` | 模型对比（SSE）：一条流一个模型，入参带 `runId` / `key` | `agent:compare:` |
| POST `/compare/runCreate`、`/compare/runList`、`/compare/runInfo`、`/compare/runDelete`、`/compare/runClear` | 运行记录：建档、列表、详情、删除、清空 | `agent:compare:` |
| POST `/compare/runStop` | 终止某一轮：断掉还在跑的流，没回来的模型记为中断 | `agent:compare:` |
| POST `/compare/workspaceList`、`/compare/workspaceInfo`、`/compare/workspaceSave`、`/compare/workspaceShare`、`/compare/workspaceDelete` | 工作区：列表、详情、保存、共享、删除 | `agent:compare:` |
| POST `/compare/feedback` | 输出反馈：赞 / 踩 | `agent:compare:` |

### 本地客户端（bot）

- 客户端自用的接口单独收在 `BotController` / `BotService`（权限键 `agent:bot:`），
  与编排（agentic）、模型对比（compare）互不依赖：客户端需要的口径在这里维护，
  不必借道调试接口、也不用为了列个模型去要调试权限。
- 模型清单：`/bot/models` 返回模型网关里这个服务级密钥实际够得着的模型
  （`{ rows: [{ name, ownedBy, contextLength }] }`，与「模型对比」同一份数据来源，各自按权限面暴露）。
  `contextLength` 是模型的上下文长度（词元数，取自网关模型配置里的「上下文长度」），
  服务端没配时为 `0`：客户端据此显示「上下文用量圆环」，未知时由用户在客户端手工指定。
- 模型对话：`/bot/chat`（SSE）由客户端自带会话历史（`messages`），服务端逐段推送
  `{ type: delta | error, data }`：`delta.data` 为 `{ content, reasoning, finishReason }`，
  与编排的流式接口同一套报文格式，客户端用同一套解析即可。
- 工具调用：客户端驱动调用循环（`tools` 定义由客户端拼好，含本地文件工具），服务端只做两件事：
  `/bot/tools` 把项目里选中的工具（工具方法 / 知识库 / 数据主题 / 知识图谱 / 编排应用）
  补全成模型可见的 function 定义，`/bot/tool` 执行其中一次调用。
  定义阶段会按当前服务端对象重新取得展示名、描述与启用状态，不使用项目里保存的旧说明；
  编排应用还按当前用户的授权角色过滤，调用时再次校验，不能靠直接构造 ref 绕过。
  工具描述按类型区分：工具方法与编排应用附加业务描述；知识库、数据主题、知识图谱只带固定能力模板，
  描述在调用结果中返回。描述不限制字数，操作者填写较长内容时保留全文和换行；参数 schema 只去掉示例、
  注释和厂商扩展，不截断描述。顶层 function name 只用于路由，不作为模型阅读的对象名称。
  `messages` 支持完整的调用链（`assistant` 的 `toolCalls` 与 `tool` 角色的 `toolCallId` / `name`），
  原样透传给网关；流式增量里的 `delta.data.toolCalls` 是网关按 OpenAI 规范分片推送的工具调用，
  客户端按 `index` 累积。
- 文件上传：客户端手上的本机文件按 multipart 直传 `/bot/upload`（`file`，可选 `name`），
  服务端转存文件服务后返回文件标识等信息（`{ id, name, type, suffix, size }`）。
  服务端读不到客户端的磁盘，本机路径进不了工具方法（如 `multimodalAnalyze`），
  所以本地文件的顺序是「先传一次拿 `id`，再把 `id` 交给工具方法」；
  类型以客户端给的 contentType 为准，缺省（含 `application/octet-stream`）时按文件名后缀补齐。
  默认落到 `fs.agent.storage.bucket` 的 `bot-uploads/` 目录，单文件上限
  `fs.agent.bot.upload.maxSize`（100MB）。
- 会话历史、落库与标题都在客户端侧（本地库），服务端只负责这一轮模型调用，
  因此这里不写运行日志、也不产生服务端会话。
- 用户代理记账：客户端以登录会话作为 Bearer 令牌访问本服务，`/bot/chat` 把该会话标识原样透传给模型网关
  （请求头 `x-auth-token`，常量取 `web.core` 的 `FeignInterceptor.HEADER_AUTH_TOKEN`）。
  密钥在网关侧开启「允许用户代理」后，这一轮调用的用量与积分
  就记到该用户、而不是服务级密钥所属用户；网关解析后不会把令牌转发给供应商。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/bot/models` | 可用模型清单：出参 `{ rows: [{ name, ownedBy, contextLength }] }` | `agent:bot:` |
| POST `/bot/chat` | 模型对话（SSE，客户端自带 messages 历史） | `agent:bot:` |
| POST `/bot/tools` | 工具定义清单：入参 `{ tools: [{ kind, id, name, toolId, methodName }] }`，出参 `{ descriptionVersion, rows: [{ ref, function }] }` | `agent:bot:` |
| POST `/bot/tool` | 执行一次工具调用：入参 `{ tool: ref, args, format? }`，`format=brief` 返回模型所需字段，`full` 或省略保持完整 JSON；出参 `{ data: <工具返回> }` | `agent:bot:` |
| POST `/bot/upload` | 上传本机文件（multipart：`file`、可选 `name`）：出参 `{ id, name, type, suffix, size }`，供后续按标识引用 | `agent:bot:` |
| POST `/bot/project/mine` | 我分享过的项目：入参 `{ name?, page?, pageSize? }`，出参 `{ page, pageSize, total, rows }`（行带 `versionCount` 与 `latestVersion`） | `agent:bot:` |
| POST `/bot/project/browse` | 浏览分享的项目：只给「已启用 + 授权命中」，出参同上并带 `mine` 标记 | `agent:bot:` |
| POST `/bot/project/versions` | 某个分享项目的版本清单：入参 `{ projectId, page?, pageSize?, name? }`（默认每页 20、上限 100，`name` 按版本号模糊检索），出参 `{ project, page, pageSize, total, rows }`（不含配置原文） | `agent:bot:` |
| POST `/bot/project/version` | 单个版本详情：入参 `{ id }`，出参 `{ project, version: { ..., content } }`，供导出 / 创建本地项目 | `agent:bot:` |
| POST `/bot/project/publish` | 发布一个版本：入参 `{ projectId, name, icon, description, version, versionDescription, content }`，出参 `{ project, version }` | `agent:bot:` |

工具定义与调用的口径与编排里的大语言模型节点完全一致（同一套 `AgenticToolService`），
因此函数名按 `[0-9a-zA-Z_-]` 归一后随 `ref.functionName` 回带；客户端调用时把该 ref 原样带回即可定位到同一只工具。
`format=brief` 由 Bot 客户端与 ReAct 调用链自动使用：知识库去掉重复正文；数据主题使用空 sql
时返回完整数据字典：`datasets` 为对象数组，每项包含 `id`、`name`、`description`
和内嵌的 `fields: { columns, rows }`；`relations` 采用 `{ columns, rows }` 列式结构。
传入 sql 查询时只返回
`{ themeName, sql, columns: [{ name, type, nullable?, precision?, scale? }], rows: [[...]] }`
等查询结果，其中 columns 只描述本次 SQL 的运行期结果类型（覆盖函数、聚合、别名列），
不重复携带数据集描述、字段注释和关联关系；
知识库同时保留文档名称与元数据，知识图谱检索同样折叠重复字段、路径结果保留起止节点；
工具方法去掉请求与响应头回显，
解析并压缩 JSON 响应中的对象数组。
该参数只控制结果格式，不进入 function schema，模型无需也不应把它作为业务参数生成。

项目分享的五个接口是客户端侧的入口：项目配置（模型、提示词、工具、环境变量、工作区等）由客户端序列化成 JSON
提交，服务端只当版本快照保存，不解释其结构；浏览与导出走同一套可见性口径（见「项目分享」一节）。

#### 客户端安装包版本

- 管理端在「智能体 / 客户端 / 版本管理」为 Windows（electron-builder NSIS `*-setup.exe`）、
  macOS（dmg）、Linux（AppImage）分别维护可自动替换的安装包；
  同一系统 / 架构可有多条版本，可指定最低支持版本、上传发布日志并启用或停用。
- 系统 / 架构取值与 Node 保持一致：`win32` / `darwin` / `linux` 与
  `x64` / `arm64` / `ia32` / `armv7l`；
  另有 `universal` 可作为该系统的通用包。检查时精确架构与通用包一起参与比较，取版本号最高的一条。
- 启动检查取该组合下版本号最高的启用记录：`hasUpdate` 表示当前版本低于它；
  `forceUpgrade` 表示当前版本低于它的 `minimumVersion`。停用版本不参与检查。
- 每个安装包归属 `stable` / `beta` 渠道，并带 0-100 的灰度比例。客户端携带本机
  `clientId`，服务端按 `clientId + platform + architecture` 做稳定分桶；未命中当前版本灰度的
  客户端会继续落到下一个对其可见的版本。`beta` 客户端在无测试包时可使用稳定包。
- 管理端可把较早版本标记为回滚目标；客户端版本高于回滚目标且目标启用时，检查结果会返回
  强制降级更新。停用问题版本可立即停止发布，后续版本必须重新提升最低支持版本。
- 启动检查、安装包下载与产品介绍页发布记录是公开接口：`POST /clientUpdate/check`（入参
  `{ currentVersion, platform, architecture, clientId, channel }`）、
  `GET /clientUpdate/download?id=`、`GET /clientUpdate/delta?id=` 与
  `POST /clientUpdate/report`；`POST /clientUpdate/releases` 分页返回指定渠道中已启用且
  已全量放量的安装包（`offset` / `limit`，单页上限 200），供 `fs-admin` 的公开介绍页聚合
  各系统最新版并按需加载历史发布日志，
  登录态失效时也能先完成强制升级判断；管理接口仍受 RBAC 保护。
- 桌面端在启动、恢复网络、业务接口返回 `90426` 以及每 4 小时定时触发检查；
  HTTP 426 与流式接口错误都会统一拉起强制升级流程。
- 安装阶段由客户端平台适配器完成真正的文件替换和重启：
  Windows 显示 NSIS 安装进度并强制重启，macOS 挂载 dmg 后原子替换 `.app`，
  Linux 原子替换当前 AppImage。安装开始前写入待更新标记，新版本启动满 3 秒后才清除；
  若旧版本重新启动，标记保留并在下次检查时报告安装失败、暂停自动重试并要求用户手动重试。
  macOS / Linux 的替换脚本还会等待最多 30 秒健康确认；超时会重启旧版本并回滚文件。
- 所有客户端业务请求会带 `x-client-version`、`x-client-platform`、`x-client-arch`、
  `x-client-id`、`x-client-channel`。agent 服务的版本拦截器对低于最低支持版本、命中回滚目标
  或版本头非法的请求返回 HTTP 426 / 业务码 `90426`，公开的 `/clientUpdate/*` 更新接口除外。
  `/bot/*` 与客户端专属的 `/skill/available`、`/skillVersion/available`、
  `/skillVersion/package` 缺少版本头时同样拒绝；管理端技能接口不受影响。
- 更新埋点写入 `fs_agent_client_update_log`：`download_started`、`update_failed`、
  `install_failed`、`install_success`；管理端「版本管理 → 更新统计」查看汇总与最近记录。
- 下载缓存按目标 SHA-512 持久化。断点续传使用 HTTP `Range`，服务器忽略 Range 时自动回退为
  从零下载；差分下载使用管理端上传时生成的 1MB 固定块 SHA-256 清单，客户端复用上一版本安装包
  的块，通过 Range 获取变化块，重建后仍必须通过整包 SHA-512 校验。差分或 Range 不可用时回退整包。
- 安装包上传时由服务端计算并保存 SHA-512（128 位十六进制）；客户端下载后必须同时核对文件大小，
  并在调用系统安装器前重新计算 SHA-512，不一致时删除下载文件并中止安装。Windows 客户端还会读取
  安装程序内部的产品版本；内部版本与发布记录不一致时中止安装。
- 当前不强制校验 Windows / macOS 代码签名；完整性由 SHA-512 校验、生产环境仅允许 HTTPS
  以及受信任的发布渠道共同保证。SHA-512 不能替代平台代码签名，发布链路仍须限制管理员权限。
- 后台维护接口：`/clientVersion/list`、`upload`、`save`、`delete`、`download`、`config`，
  权限键为 `agent:clientVersion:`（写操作分别追加 `add` / `modify` / `delete`）。
- 安装包默认写入 `fs-agent/client-versions/`，单包上限由
  `fs.agent.bot.version.maxSize` 控制（默认 1GB）。存量环境先执行
  [`docs/fs_agent_client_version.sql`](../../docs/fs_agent_client_version.sql) 建表并登记菜单 / 资源。
- 安装包上传还受前置网关 / Nginx 的请求体上限约束；部署时要把
  `/agent/clientVersion/upload` 路由的上限同步调到不小于服务端配置。

### 知识库

- 知识库：配置词嵌入模型、重排模型、召回数量与阈值、召回方式（向量、全文、混合）、
  召回范围（检索块、父子分段、全文）、分段与分块长度、重叠长度、标签与授权角色。
- 文档管理：上传文档（PDF、Word、Excel、PPT 等），解析为 Markdown，按分段、分块策略切分入库。
- 分段管理、分块管理：维护父子分段与检索块。
- 知识召回：按知识库配置做向量召回、全文召回或混合召回，可重排后返回。

词嵌入与重排通过模型网关的 `/v1/embeddings`、`/v1/rerank` 完成。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/knowledge/list`、`/knowledge/info`、`/knowledge/config` | 知识库列表、详情、下拉数据 | `agent:knowledge:` |
| POST `/knowledge/save`、`/knowledge/delete` | 保存、删除知识库 | `agent:knowledge:add`、`agent:knowledge:modify`、`agent:knowledge:delete` |
| POST `/knowledge/embedding` | 重建/补充检索块向量 | `agent:knowledge:add`、`agent:knowledge:modify` |
| POST `/knowledge/recall` | 知识召回 | `agent:knowledge:` |
| POST `/knowledgeDocument/*` | 文档上传、列表、详情、保存、删除 | `agent:knowledge:*` |
| POST `/knowledgeSegment/*`、`/knowledgeChunk/*` | 分段、分块维护 | `agent:knowledge:*` |
| GET `/maintain/createChunk` | 创建检索块索引（运维接口） | 维护接口 |
| POST `/maintain/reindexChunk` | 重建检索块索引（SSE 输出进度，可传 `knowledgeId` 限定知识库） | `agent:maintain:reindexChunk` |
| POST `/knowledgeImage/url` | 知识库原图地址签发 | 无需后台权限，按知识库授权角色判定 |
| POST `/knowledgeImage/upload` | 编辑时上传图片，返回文件标识与展示地址 | 无需后台权限，按知识库授权角色判定 |

#### 知识库图片

文档中的图谱、图表等图片上传至文件服务，归档标识记录在 `fs_agent_knowledge_image`。
agent 只负责权限判定与地址签发，原图由文件服务的 `/raw/` 接口输出：

入库流程：

- 文档上传解析时按原始位置提取图片：PDF 按图片在页面上的纵坐标插入到对应段落之间
  （正文文本仍由 PDFTextStripper 生成，质量不受影响），docx 紧随所在段落、
  pptx 紧随所在幻灯片、xlsx 紧随所在工作表；页眉页脚、文本框、版式母版、图表等
  无法定位的图片追加在文末，避免丢失。
  同一张图在文档中重复引用只入库一次。旧版 doc/xls/ppt 仅提取文本。
- PNG/JPEG/GIF/BMP/WebP 原样上传，其余矢量格式转 PNG；小于 32px 的装饰图忽略。
- 解析结果以 `{{kb-image:i}}` 标记图片插入位置，入库时替换为 `![说明](kb:文件标识)`，
  说明取自图片文件名，作为检索与无障碍文本。
- 检索块的向量计算使用去掉图片引用的纯文本（保留说明），正文与索引仍保留引用本身。

```
POST /knowledgeImage/url
{ "knowledgeId": 1, "ids": ["abc123"], "expire": 1800000 }

{
  "code": 0,
  "data": {
    "abc123": "http://127.0.0.1:7812/raw/abc123.png?time=...&expire=...&token=..."
  }
}
```

- 鉴权规则：按请求会话识别登录用户，用户需命中知识库 `role_ids` 授权角色，
  知识库未配置授权角色时仅要求登录。
  `knowledgeId` 可省略：省略时按图片自身归属的知识库逐个判权（聊天历史等无知识库上下文的场景），
  授权变更在下一次渲染即时生效，历史消息里的图片同步不可见。
- 只有归属该知识库且在用的图片才会出现在返回值中，其余情况（无权限、不存在、不属于该知识库）
  一律不返回，调用方对缺失的图片使用自身默认图兜底，避免探测图片是否存在。
- 前端默认图放在前端项目的公共目录（`public/images/no-permit.png`），不由后端输出。
- 地址由文件服务签发，有效期默认 `fs.agent.image.expire`，可通过 `expire` 覆盖，取值区间 1 分钟至 24 小时；
  地址带时效校验码，**不可持久化**，正文只存稳定标识 `![说明](kb:{图片ID})`，渲染前实时签发。
- 图片入库时须保持 `sharable=0`（文件服务默认值），否则可通过文件服务的共享图片地址绕过本接口的鉴权。
- 删除文档或知识库时，图片对象与图片记录随之一并清理：文档删除时按 `document_id` 收集，
  与其他文件合并为一次 `/file/delete` 调用；知识库删除时按 `knowledge_id` 兜底清理残留图片。
- 前端经管理端代理调用，登录态由 Spring Session 的会话 Cookie 携带，无需额外传参。

### 插件管理

- 工具：类型支持 `schema`（自定义）与 `mcp`（MCP 服务），配置调用地址、请求头、查询参数与授权角色；
  `mcpSync` 可探测 MCP 服务提供的工具、资源与提示词清单。

#### 工具方法

- 工具配置保存（或重新解析）时按类型解析出**方法清单**并落库缓存：`schema` 用 swagger-parser 完整解析 OpenAPI
  文档（JSON / YAML，`$ref`、`allOf` 一并展开），`mcp` 取同步结果里的 `tools`。
- 方法行存于 `fs_agent_tool_method`，业务唯一键 `tool_id + name`：重解析按该键 upsert，本次未出现的方法标记
  `present = 0`（软失效），人工改过的 `sort`、`status` 不覆盖；工具删除时方法一并清理。
- 参数只保留**方法级参数**（OpenAPI 的 `parameters` / `requestBody`，MCP 的 `inputSchema.properties`，含
  `name / type / required / description / in / defaultValue / enum`）；工具级 `url` / `header` / `query`
  只在后端调用与测试时使用，不进入方法参数，也不进入给模型的 tool 定义。
- 每个参数带 `schema`（对象参数含 `properties` / `required`）：设计器按字段逐个绑定执行变量。
  参数绑定为 `{ auto: true }`（由模型决定）或 `{ auto: false, value }`（手工指定内容，内容里可混排
  固定字符串与 `{{#节点标识.变量名#}}` 占位符，由运行时解析）；对象参数存
  `{ source: 'fields', fields: { 字段名: 绑定 } }`，未配置的字段仍由模型决定。
  发布校验会检查 `auto=false` 的参数是否填了内容。
- 方法名规范化为合法函数名（`[0-9a-zA-Z_-]`，超长截断并加哈希后缀），原始名记在 `origin_name` 供调用与排查；
  智能体编排按 `toolId + 方法名` 引用，方法失效时提示重新选择，不静默换方法。
- 编排发布（`/agentic/publish`）时会校验引用的工具与方法：工具存在且启用、方法存在且未失效未停用、
  执行变量绑定（引用变量 / 固定值）有取值；校验通过后把方法定义（名称、描述、参数、调用信息）快照进发布内容，
  工具后续变动不影响已发布编排。
- 技能与技能版本：维护技能基本信息与版本包，版本包上传至文件服务。
  客户端的可用技能清单（`/skill/available`）只给名称、标签、描述与版本概况
  （`versionCount` + `latestVersion`：逐项 COUNT 与「只取最新一条」的轻量查询，不读文件字段），
  不下发配置内容；版本下拉展开时再按 `/skillVersion/available` 取该技能的整份启用版本清单。
- 共享技能空间（`/skillShared/*`）：管理端安装时固定技能版本，并在保存安装记录前完成
  共享卷物化。新版本发布后必须显式重新安装，runtime 不做版本探测。是否出现在流程对话
  `@` 候选以及是否挂载到 `/skills`，由技能授权角色和当前用户角色共同决定。
  `/skillShared/versions` 返回指定技能的启用版本，供安装和换版本时选择。
  技能目录名保留原名称中的中文、空格和 Unicode；
  只有路径分隔符或控制字符会被替换，重名时才追加技能 ID。安装时直接解压到共享 PVC 的
  同名目录，同名目录原子覆盖；带时效签名的下载地址不参与 runtime revision。
  共享 PVC 文件管理位于 `/skillShared/files/*`：浏览和下载使用 `agent:skill:`，
  上传、新建目录、复制和移动使用 `agent:skill:modify`，删除使用 `agent:skill:delete`。
- MCP 服务：以 `spring-ai-mcp-server-webmvc` 暴露本地工具（`multimodalAnalyze` 多模态分析、
  `webSearch` 网页搜索、`webFetch` 网页抓取），供模型通过模型上下文协议调用。
  调用远端 MCP 时按客户端填写的端点类型原样发送：路径以 `/sse` 结尾只走 SSE，其它端点（如 `/mcp`）
  只走流式 HTTP POST；协议探测或首发请求失败时直接返回失败，不自动切换传输或换地址重试。
  - **用户鉴权**：`webSearch`、`webFetch`、`multimodalAnalyze` 在工具方法入口通过
    `ToolSessionSupport.execute()` 统一鉴权。优先使用 `x-api-key` 校验 Agent API Key；
    未带 API Key 时继续兼容登录会话（Cookie、`Authorization: Bearer` 或 `x-auth-token`）。
    API Key 同时携带有效用户会话时，按会话用户计算生效用户并代理记账；密钥无效、过期、
    禁用或用户不可用时直接报错，不回退到会话。MCP 的初始化与 `tools/list` 不做端点拦截，
    鉴权只落在真正执行工具的 `tools/call` 上。`x-trace-id` 透传到 LM 用量记录。
  - **会话传递开关**：工具配置 `fs_agent_tool.pass_session`（页面「传递用户会话」）决定调用
    工具服务（MCP / OpenAPI）时是否补 `x-auth-token`。开关开启才传；关闭时不主动传，并剔除误填进认证 header
    的当前调用方会话值。不再按 URL 判断内部 / 外部服务。
    MCP `tools/call` 与 schema 工具的 HTTP 请求都使用同一个开关。
    存量工具默认关闭；使用本服务自带的 `webSearch` / `webFetch` / `multimodalAnalyze` 时，
    可以直接在工具配置请求头里传 `x-api-key`，也可打开「传递用户会话」传 `x-auth-token`。
    调用记录里展示的 header 仍是配置原值，不会把自动补的会话回显给前端。
  - `multimodalAnalyze`：文件按内容（base64 文本 / 字节数组）、可访问地址或文件服务标识给出，
    不接受本机路径；文件上传走文件服务的 multipart 接口（前端上传后按 id 引用）。
    图片支持可选参数 `detail`（`low` / `high` / `original` / `auto`），会写入上游
    `image_url.detail`；顶层 `detail` 作用于所有图片，也可在 `files` 单项中用 `detail`
    覆盖。`low` 适合快速识图并节省 token，`high` / `original` 保留原图细节；
    该字段不发送给视频、音频。
    模型调用与 MCP 工具等待默认均为 600 秒，可分别由 `fs.agent.multimodal.timeout`、
    `fs.agent.mcp.readTimeout` 调整。
  - `webSearch` / `webFetch`：转调模型网关的 `/v1/tools/search`、`/v1/tools/fetch`
    （DeepSeek Search / Fetch API），鉴权、模型授权与按次计费与对话同一口径；
    调用端必须带登录会话，网关据此按用户代理记账。
    搜索默认返回 10 条结果（`count` 可取 1-50，`need_content` 决定是否带正文），
    抓取返回单篇网页的 Markdown 正文。两个尺寸上限可配：
    `fs.agent.web.maxContent`（抓取正文，默认 30000 字符）、
    `fs.agent.web.maxResultContent`（搜索单条正文，默认 8000 字符）。
    模型别名取 `fs.agent.web.searchModel`（默认 `deepseek-search`）与
    `fs.agent.web.fetchModel`（默认 `deepseek-fetch`），也可在工具参数 `model` 里临时指定；
    网关里需创建类型分别为「网页搜索」「网页抓取」的模型，并让服务级密钥
    `fs.agent.token` 对它们有权限，否则调用会返回模型未开通或不可用。
  - **错误返回约定**：登录失效、参数校验失败、工具无法继续执行时抛异常，由 Spring AI
    转成 MCP `CallToolResult(isError=true)`；无搜索结果、部分成功等业务分支正常返回结构化内容，
    不标记为工具失败。异常只回可读的业务原因，内部堆栈与依赖细节写日志。
    `ToolMethodService.callMcp` 会把远端 MCP 的 `isError=true` 继续映射为外层
    `success=false`，并在 `error` 字段给出 `content[].text` 的文本。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/tool/list`、`/tool/info`、`/tool/config`、`/tool/mcpSync` | 工具列表、详情、下拉数据、MCP 探测 | `agent:tool:` |
| POST `/tool/save`、`/tool/delete` | 保存、删除工具 | `agent:tool:add`、`agent:tool:modify`、`agent:tool:delete` |
| POST `/tool/methods` | 方法清单：`{ id }` 或 `{ ids: [] }`，读库缓存 | `agent:tool:` |
| POST `/tool/parse` | 解析预览：解析未保存的配置返回方法清单，不落库 | `agent:tool:` |
| POST `/tool/parseSource` | 重新解析：按已保存配置重解析并落库 | `agent:tool:add`、`agent:tool:modify` |
| POST `/tool/test` | 方法测试：按配置真正发起一次调用（MCP `tools/call` 或 OpenAPI 请求） | `agent:tool:` |
| POST `/tool/methodSave` | 方法启用 / 停用与排序（描述与参数由解析结果决定） | `agent:tool:add`、`agent:tool:modify` |
| POST `/skill/*`、`/skillVersion/*` | 技能与技能版本维护 | `agent:skill:*` |
| POST `/skillShared/list`、`/skillShared/install`、`/skillShared/remove` | 管理共享技能空间 | `agent:skill:*` |

### 项目分享（projectShare / projectVersion）

- **一个分享项目 = 基本信息 + 若干版本**：`fs_agent_project_share` 存名称、图标、描述、授权角色与状态，
  `fs_agent_project_version` 存每次发布的**项目配置快照**（`content`，客户端提交的 JSON 原文）、版本号（`name`）
  与版本说明（`description`）。客户端分享一次就追加一条版本，历史版本一直保留。
- **客户端发布**（`/bot/project/publish`）：入参
  `{ projectId, name, icon, description, version, versionDescription, content }`；
  `projectId = 0` 表示新建分享项目（此时 `name` 必填），否则在指定项目下追加版本——
  **只有分享人本人**能往自己的项目里追加版本（否则 `9403`）。
  项目名称 / 图标 / 描述随本次发布同步（留空则保持原值），所以分享一个改过名的本地项目后，列表里看到的就是新名字。
  `content` 要求是合法的 JSON 对象（客户端直接给对象或已序列化的文本都可以），上限 256KB。
  同一个分享项目下的**版本号不重复**：重复时返回 `1006` 让发布人换一个号（要修正已发布的版本就发新版本号，
  旧版本可以停用或删除）——两条 `v1.0` 谁也说不清哪条是哪条，使用者也对不上版本说明。
- **客户端浏览**（`/bot/project/browse`）：只返回「已启用 + 授权角色命中」的项目，出参带 `mine` 标记；
  版本数量与最新版本一并给出（浏览他人项目时只统计**已启用**的版本）。
  授权角色是逗号拼接的字符串，SQL 表达不了「与调用人角色有交集」，因此与 `/skill/available` 同一口径：
  先按名称 / 状态取回，再在内存里按角色过滤与分页（分享的项目量级与技能相当）。
- **我分享过的项目**（`/bot/project/mine`）：按分享人过滤，停用的项目与停用的版本对自己都可见，
  供「再次分享时选择历史项目」与回看版本记录使用。
- **版本详情**（`/bot/project/version`）：带 `content` 原文，客户端按它**导出配置文件**或**创建本地项目**；
  别人的项目要求项目已启用、版本已启用且授权命中，本人不受限。
  版本清单（`/bot/project/versions`）不带 `content`，只给版本号、说明、状态、大小（配置原文的 UTF-8 字节数）与时间，**按页取**
  （默认每页 20、上限 100，出参带 `total`；可传 `name` 按版本号模糊检索）：一个项目攒下几百个版本时，
  客户端的版本下拉先列最近几条、再按需「加载更多」，检索也走这个参数（不在前端过滤已取回的那一页）——
  卡片不会被版本数一次撑开，也不在卡片里套内嵌滚动条（页面本身就在滚）。
- **列表行的版本数量与最新版本走轻量查询**：逐个项目各一条 `COUNT` 与一条「只取最新一条」的索引查询
  （`idx_project_id`），而不是把涉及项目的全部版本记录（含 `content` 配置原文）一次查回内存里分组——
  后者在版本数上百时会把几 MB 甚至几十 MB 原文拖进来只为数一个数字。列表一页最多 60 个项目，
  这些固定的小查询换来的是「版本数涨多少，列表接口都不会跟着变重」。
- **管理端**（`/projectShare/*`、`/projectVersion/*`）：查看与管理**所有用户**分享的项目与版本记录——
  项目可按名称 / 分享人 / 状态检索、设排序与授权角色、停用、删除（删除项目时版本一并清理）；
  版本可按项目 / 版本号 / 状态检索，改版本号、版本说明与启用状态，查看配置原文（`/projectVersion/info`），
  停用或删除单个版本。管理端不修改 `content`：配置以发布时的快照为准。

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/projectShare/list`、`/projectShare/info`、`/projectShare/config` | 分享项目列表、详情、下拉数据 | `agent:projectShare:` |
| POST `/projectShare/save`、`/projectShare/delete` | 保存（含授权角色与状态）、删除（连版本一并清理） | `agent:projectShare:add`、`agent:projectShare:modify`、`agent:projectShare:delete` |
| POST `/projectVersion/list`、`/projectVersion/info`、`/projectVersion/config` | 版本列表（不含配置原文）、详情（含原文）、下拉数据 | `agent:projectShare:` |
| POST `/projectVersion/save`、`/projectVersion/delete` | 改版本号 / 说明 / 状态、删除版本 | `agent:projectShare:modify`、`agent:projectShare:delete` |

## 权限

权限键为 `agent:{controller}:{action}`，资源归属智能体应用（`application_id = 308`）。

| 权限 | 覆盖的控制器 | 对应页面 |
| --- | --- | --- |
| `agent:agent:` | AgentController | 智能体：应用管理 |
| `agent:agentic:` | AgenticController | 智能体：应用管理（编排列表）、应用编排（画布、调试运行、发布、外部调用） |
| `agent:apiKey:` | ApiKeyController | Agent 外部调用密钥：列表、启用状态、流程范围与 Secret 维护 |
| `agent:chat:` | ChatController | 模型对话：模型调试、模型对话、模型对比 |
| `agent:knowledge:` | KnowledgeController、KnowledgeDocumentController、KnowledgeSegmentController、KnowledgeChunkController | 知识库：知识管理、文档管理、分段管理、知识召回 |
| `agent:tool:` | ToolController | 插件管理：工具管理、MCP 服务 |
| `agent:skill:` | SkillController、SkillVersionController、SharedSkillController | 插件管理：技能管理、版本管理、共享技能 |
| `agent:projectShare:` | ProjectShareController、ProjectVersionController | 项目分享：分享的项目、版本记录 |
| `agent:bot:` | BotController | 本地客户端：模型清单、模型对话 |

## 前端页面

前端通过 `/api/{app}{uri}` 访问后端，智能体相关页面使用 `app=agent`：

| 路径 | 说明 |
| --- | --- |
| `/agent/agentic/list` | 智能体应用管理 |
| `/agent/agentic/model` | 智能体应用编排（画布：新增、修改、调试运行、发布） |
| `/agent/agentic/statistic` | 流程统计（会话数量与对话轮次时间轴、流程 / API Key / 用户排名） |
| `/agent/chat/demo`、`/agent/chat/dialog`、`/agent/chat/compare` | 模型调试、模型对话、模型对比 |
| `/agent/knowledge/list`、`/agent/knowledge/document`、`/agent/knowledge/segment`、`/agent/knowledge/recall` | 知识库管理 |
| `/agent/plugin/tool`、`/agent/plugin/mcp`、`/agent/plugin/skill`、`/agent/plugin/skillVersion`、`/agent/plugin/skillShared` | 插件管理 |
| `/agent/bot/projectShare`、`/agent/bot/projectVersion` | 项目分享管理、版本记录（客户端发布上来的分享项目） |

## 部署配置

| 配置项 | 说明 |
| --- | --- |
| `spring.datasource.agent.*` | 数据源：url、username、password、`table-prefix=fs_agent_` |
| `rpc.agent.name`、`rpc.agent.rest` | 服务注册信息，管理端 `/api/agent/**` 按 `rpc.agent.rest` 转发 |
| `rpc.lm.rest` | 模型网关地址，对话转发、词嵌入、重排经此调用 |
| `fs.agent.token` | agent 访问 LM 的唯一服务级模型密钥；外部调用方身份由 agent API Key 单独管理 |
| `fs.agent.web.searchModel` / `fs.agent.web.fetchModel` | MCP 网页搜索 / 抓取使用的网关模型别名，默认 `deepseek-search` / `deepseek-fetch`；也可由工具参数 `model` 临时指定 |
| `fs.agent.multimodal.timeout` | MCP 多模态分析调用模型网关的读超时（毫秒），默认 600000 |
| `fs.agent.mcp.connectTimeout` / `fs.agent.mcp.readTimeout` | MCP 工具调用的连接 / 等待超时（毫秒），默认 10000 / 600000 |
| `fs.agent.web.maxContent` / `fs.agent.web.maxResultContent` | 网页抓取正文、搜索单条结果正文的字符上限，默认 30000 / 8000 |
| `fs.agent.image.expire` | 原图地址签发有效期（毫秒），默认 1800000 |
| `fs.agent.storage.bucket` | Agent 文件的统一存储桶，默认 `fs-agent`；各业务场景使用唯一的顶层目录 |
| `rpc.file.rest` | 文件服务地址，图片上传与地址签发经此调用 |
| `fs.format.date` | 日期格式 |

服务端口默认 `7827`，服务名 `fs-agent-service`，
JPA 表前缀策略为 `com.iisquare.fs.web.agent.dsconfig.NamingStrategy`。

## 数据与存储

- MySQL：`fs_agent_agentic`（编排草稿与发布内容）、`fs_agent_api_key`（外部调用密钥）、
  `fs_agent_agentic_chat`（会话）、
  `fs_agent_agentic_dialog`（会话消息）、`fs_agent_agentic_log`（运行日志）、
  `fs_agent_knowledge`、`fs_agent_knowledge_chunk`、`fs_agent_knowledge_document`、`fs_agent_knowledge_image`、
  `fs_agent_knowledge_segment`、`fs_agent_project_share`（分享的项目）、`fs_agent_project_version`（项目版本）、
  `fs_agent_skill`、`fs_agent_skill_version`、`fs_agent_tool`，
  建表语句见 `docs/fs_project_agent.sql`。工具表通过 `pass_session` 控制是否传递用户会话。
- 流程统计的明细查询走 MyBatis（`mapper/AgenticStatisticMapper.xml`），与 JPA 共用同一数据源
  （`spring.datasource.agent`，即 `@Primary` 的 `agentDataSource`）。
- Elasticsearch：检索块集合 `fs_lm_knowledge_chunk`。
- 文件服务：统一使用 `fs-agent` 桶，具体布局如下；桶需先在建好的 MinIO / S3 中存在。

```text
fs-agent/
  bot-uploads/{yyyyMMdd}/                客户端上传的普通文件
  agentic-uploads/{yyyyMMdd}/            网页端智能体编排上传的附件
  client-versions/{versionId}/           桌面端安装包
  knowledge-documents/{knowledgeId}/{yyyyMMdd}/  知识库原文档
  knowledge-images/{knowledgeId}/{yyyyMMdd}/     知识库文档内嵌图片
  skill-versions/{skillId}/              技能版本包
```

  Agent 服务通过 `StreamFileUploader` 调用文件服务 `/file/upload` 写入，文件服务负责落
  `fs_file_archive` 并写 S3。读取统一按文件 ID 调 `/file/url` 或 `/file/download`，最终由
  `/file/{id}`、`/raw/{id}` 读取 S3；删除按文件 ID 查 `fs_file_archive` 中保存的实际
  `bucket + filepath`。因此旧桶中的历史对象仍可按原记录读取，迁移步骤见
  [`docs/fs_agent_storage_migration.md`](../../docs/fs_agent_storage_migration.md)。

#### 会话表结构说明

- `fs_agent_agentic_chat`：`agentic_id` 归属编排（列表按编排直查，不再子查询运行日志）、`leaf_id` 当前分支尾、
  `deleted_time` / `deleted_uid` 标记删除与删除人；不存删除原因与描述。
- `fs_agent_agentic_dialog`：`parent_id` 消息树父节点、`reference` 工具调用明细与图表、
  `feedback_*` 点赞点踩；不存意图识别、结束原因与审核字段——会话审核若要做成闭环，
  另建审核表留痕（多次审核）比在消息行上放单值列更合适。
- `fs_agent_tool.content_hash` / `parse_status` 已删除：标注为「解析缓存 / 解析状态」用，
  但保存与手动重解析都会真实重解析，页面提示读的是 `parse_error`，两者从未被读取。
