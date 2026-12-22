# BI(Business Intelligence，商业智能)

数据矩阵、智能报表、自定义大屏、SQL工作台、智能问数。
如需对数据做用户角色隔离，可考虑增加工作空间，不同工作空间下的数据相互独立。

## 技术

- 大数据：异构数据源计算。
- 人工智能：机器学习、智能推荐。
- 大屏设计器：数据可视化、钻取、组态化。

## 概念

### 大数据标准化
1. 数据接入。
2. 数据预处理。
3. 数据存储。
4. 数据处理。
5. 数据可视化。
6. 数据治理。
7. 安全与隐私保护。

## 功能

### 数据源
- 数据源仅配置数据存储服务，Excel和API单独管理。
- 通过SQL创建数据集，支持定时任务持久化到Doris中用于加速查询。
- 将数据源接入Trino中，数据集作为视图面向应用端提供服务。
- 关系库支持 MySQL、Apache Doris、PostgreSQL 与达梦 DM8；达梦数据源的“数据库名”填写 schema，留空时使用登录用户默认 schema。
- 智能查询可以配置数据集、数据集关联关系，由大模型生成SQL查询结果。
- 数据集SQL支持内置变量：用户标识、用户名、用户昵称、角色（逗号分隔的多个ID、空时为0）。

### 数据加工
- 基于DAG数据流程图，组合算子，生成目标数据。
- 支持近实时流计算和离线批处理。
- 支持传统机器学习算法、常用深度学习模型、智能推荐等功能。

### 数据集，基于数据源
- 基于单个或多个数据源生成数据维度和度量，自动维护计算结果。
- 支持表、字段别名，表关联、过滤，数据筛选，分组聚合。
- 支持在线预览、自定义查询，提供API调用和批量导出等功能。

### 数据矩阵，基于数据集
- 指定数据集的某一列作为行号，用于展示定制化数据表单。
- 按照行列确定数据单元，支持单元格公式计算。
- 支持循环列表配置，采用特殊字符标识行开始和行结束。
- 支持单元格引用分析，可视化追溯数据来源。

### 数据主题，基于数据集
- 组合多个数据集，并以外键方式配置数据集之间的多字段关联关系。
- 支持主题标签与角色授权，作为统一的数据语义配置供智能查询、报表等场景复用。

### 查询日志，基于查询行为
- 只记录真正执行的 SQL 查询：即席查询（SQL查询）、数据集查询与数据主题查询统一记录查询日志；
  获取主题详情、数据字典等元数据操作不产生日志，日志表里不会再出现空 SQL 的记录。
- 日志包含查询时间、查询用户、来源IP、请求地址、查询语句、耗时、返回行数与结果状态等关键信息；
  失败时额外记录异常原因与详细内容（异常消息及根因、SQL解析或数据集校验明细），便于定位问题。
- 智能体（大模型）数据主题工具按主题发起的查询会带上主题标识，日志中可直接定位查询所属的数据主题。
- 日志写入失败不影响查询结果；支持按查询类型、状态、查询对象、查询用户与查询时间范围检索。

### 定时任务
- 可手动或定时触发数据加工、数据集、数据矩阵计算任务。
- 并设定中间计算结果缓存日期格式和保留时长。
- 支持防抖、节流等配置，自动维护失败重试队列，数据写入具备幂等性。

### 报表，基于数据集
- 基于单个数据集创建数据表格或报表。
- 支持动态查询计算，用于层级结构的钻取。
- 支持指标、饼图、柱状图、雷达、漏斗、桑基、关系穿透等常用图形。
- 提供报表分享和iframe嵌入，可快速集成在第三方系统页面中。

### 数据大屏，基于数据集
- 提供独立的大屏设计器，通过拖拽、点选和属性面板组合文本、指标卡、表格、常用图表及 AntV DataV 风格标题、边框、扫描、网格和分割装饰。
- 布局容器支持自由定位、相对定位、固定定位、弹性布局和栅格布局，并可递归嵌套；弹性布局可配置方向、换行、主轴/交叉轴对齐及子项伸缩，定位布局的位置和宽高支持像素、百分比及撑满父容器；栅格布局支持固定行高和按行列数等分填满。
- 画布区分设计基准与显示尺寸，显示宽高支持像素和百分比；图表、表格和文本在组件内部自适应尺寸。
- 右侧属性面板分为“数据”和“样式”页签，采用紧凑折叠分组、双列数值输入和可视化对齐操作；通用样式覆盖填充、描边、内外边距、字体、阴影、背景模糊、对齐、透明度、溢出与叠放层级。
- 每个数据组件独立选择数据集，自由组合多个维度和多个聚合指标，并支持 AND/OR 条件过滤。
- 画布按 1920 × 1080 设计，编辑器和只读预览均等比适配屏幕；预览页面支持浏览器全屏。
- 提供实时数据刷新、撤销/重做、组件复制/删除、图层面板和未保存提醒。
- 提供大屏模板管理。模板在独立配置页集中维护基础信息、页面布局、通用组件样式和特殊组件个性化样式；基于模板创建大屏时生成空白画布并继承模板配置。
- 新建和编辑大屏均直接进入设计器，大屏名称、状态、排序、描述和引用模板在右侧“数据”页签的根画布信息中维护，通过顶部“保存”统一提交。
- 大屏保存引用的模板 ID。已有大屏切换模板时只更新后续新增组件的默认样式，现有组件和画布保持不变。

### 故事，基于报表
- 在线制作PPT，方便动态展示数据报表。

## 接口

| 接口 | 说明 | 权限 |
| --- | --- | --- |
| POST `/dataQueryLog/list` | 查询日志列表，支持类型、状态、查询对象、查询用户与查询时间过滤 | `bi:dataQueryLog:` |
| POST `/dataQueryLog/info` | 查询日志详情 | `bi:dataQueryLog:` |
| POST `/dataQueryLog/delete` | 删除查询日志 | `bi:dataQueryLog:delete` |
| POST `/dataQueryLog/config` | 查询类型、状态与排序字典 | `bi:dataQueryLog:` |
| POST `/dashboard/list` | 数据大屏列表 | `bi:dashboard:` |
| POST `/dashboard/info` | 数据大屏详情 | `bi:dashboard:` |
| POST `/dashboard/save` | 新增或修改数据大屏；保存 `templateId` 引用，新建时应用模板布局与组件默认样式 | `bi:dashboard:add` / `bi:dashboard:modify` |
| POST `/dashboard/delete` | 删除数据大屏 | `bi:dashboard:delete` |
| POST `/dashboard/search` | 按数据集、维度、指标和过滤条件查询图表数据 | `bi:dashboard:search` |
| POST `/dashboard/templates` | 获取创建大屏可用的启用模板 | `bi:dashboard:` |
| POST `/dashboard/template` | 获取指定启用模板的完整配置，用于设计器即时应用 | `bi:dashboard:` |
| POST `/dashboardTemplate/list` | 大屏模板列表 | `bi:dashboardTemplate:` |
| POST `/dashboardTemplate/info` | 大屏模板详情 | `bi:dashboardTemplate:` |
| POST `/dashboardTemplate/save` | 新增或修改大屏模板 | `bi:dashboardTemplate:add` / `bi:dashboardTemplate:modify` |
| POST `/dashboardTemplate/delete` | 删除大屏模板 | `bi:dashboardTemplate:delete` |

数据大屏模板建表、菜单和权限初始化脚本见 `docs/fs-project-bi-dashboard-template.sql`。

## 最佳实践

### 即席查询

- Spark可动态配置数据源，支持UDF和嵌入MapReduce处理
- Trino谓词下推的查询性能较高，通过配置文件接入数据源
- 在处理大数据量小范围的筛选查询时，可将固定逻辑配置为Trino查询，结合Spark处理动态逻辑

# BI 流批一体计算任务编排

在 `bi` 模块下提供流批一体的计算任务编排能力：流计算通过 `web:flink` 执行，批处理通过
`web:spark` 执行；支持指定节点调试、批处理定时调度、远程集群配置与提交、作业运行状态监控
预警与自动恢复。

## 数据模型

| 表 | 说明 |
| --- | --- |
| `fs_bi_cluster` | 远程 Spark/Flink 集群连接配置，`content` 为 JSON 提交配置；编排不选择集群即为本地执行 |
| `fs_bi_deployment` | 流式计算部署/管控任务，`desired_state=RUNNING` 表示在管控列表，`STOPPED` 表示已移出管控 |
| `fs_bi_job` | 作业运行实例，通过 `deployment_id`、`attempt_no`、`parent_job_id` 组成可追溯恢复链 |
| `fs_bi_diagram` | 追加 `cluster_id`、`resource_amount`、`expression`、`schedule`、`notify`、`auto_recover`、`max_retry`、`checkpoint_enabled`、`checkpoint_path`、`checkpoint_interval` 及检查点高级参数、`last_time`、`next_time` |

建表脚本见 `docs/fs-project-bi-job.sql`。

## 集群配置示例

Flink（REST 提交）：

```json
{
  "submitType": "rest",
  "rest": "http://flink-host:8081",
  "webUi": "http://flink-web.example.com:8081",
  "parallelism": 2
}
```

`webUi` 可选，仅用于生成作业与日志页链接；未配置时使用 `rest` 地址。

Spark（命令行提交）：

```json
{
  "submitType": "command",
  "master": "yarn",
  "deployMode": "cluster",
  "home": "/opt/spark",
  "conf": { "spark.executor.memory": "2g" }
}
```

作业 Jar 和入口类属于计算服务部署配置：

- `web:spark` 使用 `spark.jobJar`；
- `web:flink` 使用 `flink.jobJar`。

安装目录属于集群的命令行提交参数，分别在集群配置中填写 `home`；REST 模式不需要安装目录。

入口类由平台按引擎固定，不再作为集群连接配置的可编辑项。服务会清理集群 `content`
中的 `jar`/`entryClass` 历史字段。提交时作业参数仍使用
编排流程的 Base64 快照或 `diagramUrl`，由 `FlinkApplication` / `SparkApplication` 的
`main` 载入执行。

固定作业 JAR 只提供计算引擎入口，不需要把节点 JAR 合并进去。每次提交会从当前
编排的 `Jar` 节点提取非空 `options.jarURI`，去重后作为本次作业依赖分发：

- Spark：由 `SparkRunner.addJars` 注册到本次 SparkContext，Executor 通过用户代码类路径加载；
- Flink 命令行：为每个节点 JAR 追加 `-C <url>`；
- Flink REST：在本次 `/jars/{id}/run` 请求的 `flinkConfiguration.pipeline.classpaths`
  中提交节点 JAR，不修改上传的固定 `flink.jobJar`。

远程计算节点必须能够访问节点 JAR 地址。`jarURI` 为空的本机 classpath 模式不参与远程分发。

Spark 命令行提交可配置 `deployMode`：

- `client`：Driver 运行在提交作业的 `web:spark` 主机，服务主机必须能被 Worker 访问；
- `cluster`：Driver 运行在 Spark Worker，生产环境通常优先使用；
- Standalone REST 提交固定使用 cluster 模式。

编排流程的 `resourceAmount` 是提交级资源上限，`0` 表示由引擎默认策略决定：

- Spark：映射为 `spark.cores.max`，限制作业可申请的总 core 数；
- Flink：映射为提交并行度，同时限制流程节点的并行度不超过该值。

该配置随编排保存，并写入作业快照，不依赖集群连接配置中的默认并行度。历史数据新增
`resource_amount` 字段可执行 `docs/fs_bi_diagram_resource_amount_upgrade.sql`。
集群表已移除冗余的运行模式字段，已有数据库可执行
`docs/fs_bi_cluster_cleanup.sql`。

## 接口

编排流程（`web:bi`）：

- `POST /bi/diagram/{info,list,save,delete,config}`：编排流程 CRUD
- `GET /bi/dag/diagram?id=`：导出原始计算有向无环图
- `GET /bi/dag/diagram?id=&execution=true`：导出已展开数据源的执行配置，仅限开发/测试环境本机调用
- `POST /bi/dag/run`：提交作业（`{id, clusterId, data}`），需要 `bi:diagram:run`
- `POST /bi/dag/debug`：指定节点调试（`{id, nodeId, previewLimit}`），返回各节点输出，需要 `bi:diagram:run`

Flink 节点调试会执行到目标节点，并通过 Flink Collect Sink 返回真实数据。流处理节点
默认最多等待 10 秒；达到 `previewLimit` 后立即取消调试作业，后续 1 秒无新数据时
提前返回当前结果。未收到数据时会返回消费位置、主题分区和消息生产情况的检查提示。
调试目标为写入节点时会执行已构建的写入图；控制台输出节点会在 Flink 服务控制台
打印记录，其他下游节点不会因为调试上游节点而执行。
- `POST /bi/dag/tables`：读取数据源可选资源（`{datasourceId}`），支持关系库表/视图、MongoDB 集合、Elasticsearch 索引和 Kafka 主题
- `POST /bi/dag/columns`：读取指定表的字段结构（`{datasourceId, table}`）

### 节点即时调试

调试请求会同时返回 `execution`（逐节点类型、耗时、状态、异常）和 `outputs`
（Dataset 的 schema、最多 20 行数据样例）。设计器在画布下方直接展示执行明细与输出样例，
不再跳转页面；`outputs` 键名使用 `dag_{diagramId}_{cellId}`，与画布节点保持一致。

调试模式会自动向上游数据源注入读取限制：

- MongoSource：聚合管道末尾追加 `$limit`，并使用单分区读取。
- JDBCSource：将原查询包装为 `SELECT * FROM (...) fs_debug_source LIMIT N`。
- ElasticsearchSource：通过 `es.scroll.limit` 限制实际拉取文档数，并在 Dataset 上再次限流。
- Neo4jSource / OntologySource：在 Cypher 末尾追加或收紧 `LIMIT N`；Cypher 使用参数化
  `LIMIT $limit` 时保留语句自身的参数约束。
- 正常作业提交不注入上述限制。

### 关系型数据库读取

`JDBCSource` 在 Spark 下支持两种读取模式：

- 普通查询：使用 Spark 原生 `jdbc`。分区读取由 `partitionEnabled` 显式控制，默认关闭；
  关闭时可保留分区配置但不传给 Spark，开启后才会校验并应用分区字段、上下界和分区数。
- 游标分页：使用项目内置的 `jdbc-roll`，按遍历字段排序并逐页读取。适合大表、
  单次结果集过大或长查询容易超时的场景。

游标分页固定单分区，不能同时配置 Spark 分区字段或分区数。遍历字段按填写顺序生成
复合游标条件，必须唯一、非空、可排序，通常使用主键，并建议建立联合索引。
默认每页读取 1000 条。多配置遍历在多组参数分别生成查询后，仍可对每次查询使用游标分页。
字符串参数在 SQL 中需要自行保留引号，例如 `tenant_id = '#{tenantId}'`。

设计器通过表结构接口读取主键元数据。通过“获取表名”生成查询且遍历字段为空时，会自动填入
该表主键；联合主键按主键序号组合。手工 SQL 或主键不可知的视图仍需手动填写遍历字段。

游标分页的起始位置由 `rollStartEnabled` 显式控制，默认关闭并从查询结果头部开始读取。
开启后通过 `rollStartAfter` 传入上次处理到的遍历字段值并增量续跑；该位置按遍历字段顺序比较，
只读取严格位于其后的记录，不会再次读取游标所指的那一行。单字段可配置 `{"id":100}`；
复合游标必须为每个遍历字段提供值，例如 `{"tenant_id":"A","id":100}`。字段值允许为 `null`
（数据库 `NULL`）或空字符串 `""`，各值也可使用上游参数，例如 `{"id":"#{lastId}"}`。

为保证跨数据库语义一致，游标排序统一把 `NULL` 视为最小值并排在非空值之前；空字符串仍按普通
字符串参与比较。分页过程中读取到 `NULL` 字段时也会生成对应的 `IS NULL` / `IS NOT NULL` 条件。

### 数据写入节点

`ConsoleSink`、`JDBCSink`、`MongoSink`、`Neo4jSink`、`OntologySink`、`ElasticsearchSink`
和 `KafkaSink` 均完整注册在 Spark/Flink 的批处理与流处理模式，设计器不再按引擎或模式
置灰数据写入节点。

- Spark 流处理通过 Structured Streaming `foreachBatch` 复用批写实现，并为
  JDBC、MongoDB、Neo4j、本体和 Elasticsearch 写入分别生成独立检查点目录。
- Flink 流批共用 DataStream 写入节点，连接器内按节点批大小缓冲后提交；JDBC 支持
  append/overwrite/upsert，MongoDB 支持 insert/replace/update，Neo4j 与本体写入
  继续使用 `$rows` 执行 Cypher。
- JDBC 写入新增 `transaction` 开关，默认 `false`。Spark `upsert` 关闭时按 `batchSize`
  自动提交，开启后整个 upsert 批次使用同一显式事务；Flink JDBC 关闭时每个批次自动提交，
  开启后每个批次在同一事务中提交或回滚。Spark 原生 `append/overwrite` 仍由 Spark 按
  分区提交，不做全局事务包装。Flink `overwrite` 的清理动作会先提交，后续批次失败时
  可能存在空表或部分数据，需要原子覆盖时应结合数据库自身能力处理。
- 所有数据写入节点的参数区均展示“启用显式事务”：MongoDB Bulk、Elasticsearch Bulk、HTTP 和
  控制台写入固定关闭并禁用；Neo4j/本体写入的每个 `UNWIND` 批次本身是自动提交事务，跨批次
  事务开关同样禁用；Kafka 事务由 Flink 投递语义（`EXACTLY_ONCE` + 检查点）控制。
- 外部存储写入采用至少一次语义；需要任务恢复后避免重复数据时，应使用数据库 upsert、
  MongoDB 主键替换、Neo4j MERGE 或 Kafka Exactly-Once 等幂等写入配置。

### Elasticsearch 与 Neo4j 节点

Spark 批处理与 Structured Streaming 提供以下通用数据源节点：

- `ElasticsearchSource`：按索引读取 Query DSL 结果，可限制返回字段和读取条数。
- `ElasticsearchSink`：按配置写入索引，支持 `index/create/update/upsert`、主键字段和批大小。
- `Neo4jSource`：执行带参数的 Cypher 查询。单返回列是节点或映射时，结果属性展开为
  Dataset 顶层字段；节点额外携带 `_elementId` 和 `_labels`，关系额外携带类型与端节点标识。
- `Neo4jSink`：上游 Dataset 每批转换为 `$rows`，通过 `UNWIND $rows AS row` 执行写入。
  Cypher 由节点自行提供，因此 MERGE、关系写入、更新和删除语义均可按业务定义。

Neo4j 数据源配置使用 Bolt/Neo4j URI、用户名、密码、数据库和连接池参数。Neo4j 节点引用的
数据源由“数据源管理”统一维护，执行前才展开连接凭据，不会写回编排配置。

### Kafka 消息队列节点

`KafkaSource` / `KafkaSink` 同时注册在 Spark 与 Flink 的流处理、批处理模式：

- 数据源既可通过“数据源管理”中的 Kafka 连接引用，也可继续在节点上直接填写服务地址，兼容历史编排。
- 支持 `PLAINTEXT`、`SASL_PLAINTEXT`、`SASL_SSL` 等安全协议和自定义消费者/生产者参数。
- Spark 读取结果保留 Kafka 原始列，并额外生成字符串 `message` 列；Flink 读取输出
  `{topic, partition, offset, timestamp, message}` JSON。
- 批量读取通过 `startingOffsets` / `endingOffsets` 形成有界区间，支持 `earliest`、`latest`
  和分区 offset JSON，例如 `{"orders":{"0":100,"1":200}}`；Flink 额外支持 `committed` 和
  `timestamp:毫秒`。
- Flink Kafka Source 在节点上独立配置 `commitMode`：`CHECKPOINT`、`AUTO` 或 `NONE`；
  `AUTO` 模式使用节点级 `autoCommitInterval`，不继承其他 Source 或流程默认值。
- 同一任务中的多个 Kafka Source 可以分别使用不同消费组和提交策略。
- 未填写消费组时，Flink 按“流程、目标集群、节点”生成稳定且隔离的默认消费组，避免多个节点抢分区；
  生产环境仍建议显式填写业务消费组。
- 自动提交只保存 Kafka 消费位移，不保存 Flink 窗口、聚合等内部状态。若希望从消费组已提交位置开始，
  `startingOffsets` 应使用 `committed`；尚无有效提交记录时任务可能启动失败。
- 写入节点默认读取 `message` 字段，也可指定其他消息字段；Spark 与 Flink 均支持动态主题：
  从消息 JSON 指定字段取值。动态分区和 Flink 投递语义仅适用于 Flink。
- Spark 流写入使用独立 checkpoint，未配置时按流程、集群和节点自动生成，避免多个 Kafka 写入节点共用检查点。
- Flink Kafka 写入选择 `EXACTLY_ONCE` 时，会校验任务检查点已启用且检查点语义为 `EXACTLY_ONCE`，
  否则在提交前直接拒绝，避免事务永远无法提交。

RabbitMQ 当前没有随 Flink 2.x / Spark 3.5 一并提供的稳定通用连接器，本期暂不内置；
后续可按独立连接器或自定义 Source/Sink 扩展，不影响 Kafka 节点。

### CDC 变更捕获节点

Flink 流处理模式提供三类原生 CDC 读取节点：

- `MySQLCapture`：基于 Binlog，支持数据库/表正则、启动位置、Server ID、分片、结构变更和新增表扫描。
- `PostgreSQLCapture`：基于逻辑复制，支持 Schema/表正则、`pgoutput`/`decoderbufs`、复制槽和快照模式。
- `MongoCapture`：基于 Change Stream，支持数据库/集合正则、存量复制、完整变更日志和轮询参数。

三类节点都可以从“数据源管理”选择对应连接，并兼容直接填写连接信息的历史方式。输出统一为
Debezium JSON 字符串，可直接接入 Kafka 写入节点或后续自定义处理节点。

部署侧要求：

- MySQL 开启 Binlog，使用 `ROW` 格式并配置唯一的 Server ID。
- PostgreSQL 开启 logical replication，按需设置 `wal_level=logical`，并授予复制与发布槽权限。
- MongoDB 使用副本集或 mongos，并授予 Change Stream 所需权限。
- CDC 为持续流任务，依赖 Flink checkpoint 保存和恢复消费位置。

Spark 3.5 没有项目可直接复用的原生 CDC Source，本期没有用普通 JDBC 轮询模拟 CDC。

CDC Source 本身没有确定的结束位置，因此只在 Flink 流处理模式开放。设计器切换引擎或处理模式时，
节点面板不会隐藏其他节点，不兼容的节点会置灰并禁止拖入画布。

### 知识图谱本体节点

`OntologySource` 和 `OntologySink` 用于把 BI 编排与知识图谱本体联动：

- 读取：选择本体和实体后，按实体标签生成 `MATCH`；属性过滤和排序字段必须在本体中已声明。
- 写入：按实体主键生成 `MERGE`，并从上游 Dataset 中筛选本体已声明字段后写入 Neo4j。
- 本体中的必填字段会作为写入前置校验；未声明字段不会写入图节点。
- 本体选择只用于生成 Cypher 与校验，图数据仍由节点选择的 Neo4j 数据源承载。
- 知识图谱写入与通用 Neo4j 写入相同，可在 Spark/Flink 的批处理与流处理中使用。

通用 `Neo4jSource/Neo4jSink` 适合复杂 Cypher；本体节点适合遵循知识图谱模型的标准化读写，
两者可以混合使用。

### 通用处理节点

设计器的“数据加工”分组提供以下处理节点：

- `FilterTransform`：按字段和条件过滤数据。Spark 将上游 Dataset 转为过滤表达式；Flink
  同时兼容 `Row`、`JsonNode` 和 JSON 字符串输入，CDC 数据可使用 `after.status` 等点路径。
- `UnionTransform`：按入边顺序合并多个上游数据，要求参与合并的数据结构一致。
- `ConvertTransform`：按 `target/source/clsType` 映射字段并转换类型。Spark 输出 Dataset，
  Flink Row 输入保持 Row 输出，JSON 和 JSON 字符串输入输出 JsonNode。设计器会根据
  映射节点的连线读取上游输出 schema，并从下游 JDBC 目标表读取列定义；字段可点击加入映射，
  属性面板以表格展示字段、anchor 和连接线，可拖拽 anchor 重新连接或按同名自动匹配。
- `WindowTransform`：Flink 流处理窗口，支持可选的按键字段。窗口达到最大条数或窗口时间
  到期时触发，复用 `CountTimeoutTrigger`，输出包含窗口起止时间、键、条数和明细的 JSON 批次。
- `AggregateTransform`：按 `groupBy` 字段分组，并通过 `aggregations` 配置
  `count(*) AS total` 等聚合表达式。
- `SortTransform`：按指定字段升序或降序排列。
- `LimitTransform`：限制输出行数。

过滤和数据合并支持流处理与批处理。分组聚合、排序和行数限制只在批处理模式开放，
避免在无界流上引入无限状态或无法得出结果的处理语义；更复杂的连接、窗口和去重逻辑
可继续使用 SQL 节点或自定义 JAR 节点。Flink 窗口当前使用处理时间语义。

预览行数可通过后端配置调整：

```yaml
fs:
  bi:
    debug:
      preview-limit: 20
```

### 自定义 JAR 节点

设计器通过以下接口上传、扫描和下载节点 JAR：

- `POST /bi/diagram/jar/upload`：multipart 字段 `file`，仅接受 JAR
- `POST /bi/diagram/jar/list`：按 `keyword` 分页检索文件名、SHA-256 或作业节点
- `GET /bi/diagram/jar/info?id=`：读取单个 JAR 及已解析节点
- `GET /bi/diagram/jar/nodes?id=`：读取指定 JAR 内可用的 `DAGSource`、`DAGTransform` 和 `DAGSink`
- `GET /bi/diagram/jar/download?id=`：供计算引擎加载插件

插件类需实现 `com.iisquare.fs.base.dag.core.DAGSource`、`DAGTransform` 或
`DAGSink`。设计器会从 JAR 读取输入/输出类型，并将插件包装为
`Jar` 节点；拖入画布后按正常节点方式连接上下游即可执行。

#### JAR 版本加载与生效

节点 JAR 由 `JarClassLoader` 加载。该加载器对插件自有类采用受控 child-first，
上传 JAR 中的同名类优先于宿主基础环境中的旧版本；JDK、DAG 框架、Spark/Flink API、
Jackson、日志等共享类型仍委托父加载器，确保跨插件边界 API 类型一致。

| 执行方式 | 本次作业如何获得节点 JAR | 更新同名类后的生效方式 |
| --- | --- | --- |
| 本地 Flink | 将节点 JAR URL 写入本作业环境的 `pipeline.classpaths`，本地 TaskExecutor 用户代码类加载器可直接加载 | 重新提交新作业即可，无需重启 `web:flink` |
| 远程 Flink | 命令行使用 `-C`，REST 使用 `flinkConfiguration.pipeline.classpaths` | 重新提交新作业即可，无需重启计算服务 |
| 远程 Spark | 每次提交启动独立应用，由 `addJars` 分发节点 JAR | 重新提交新作业即可，无需重启 `web:spark` |
| 本地 Spark | `JarNode` 加载驱动侧类，`addJars` 注册到常驻 SparkContext/Executor | 替换同名作业类后在“运行状态”页重启本地 SparkContext，并重新提交 |

本地 Spark 复用常驻 SparkContext，已经加载的同名类不能由新增 `URLClassLoader` 卸载。
上传不同类名的新节点无需重启；已有同名节点必须重建 SparkContext。重建入口位于
“BI 运行状态维护”页，只影响当前 `web:spark` 的内嵌 SparkContext：

- 需要独立的 `bi:maintain:restart` 权限，前端按钮隐藏与后端接口校验同时生效；
- 前端接口为 `POST /bi/maintain/spark/restart`，BI 服务再通过签名 RPC 调用计算服务；
- 请求必须携带 `confirm=RESTART`，防止误触；
- 存在运行中的本地批处理、流查询或其他 Spark 请求时拒绝重启，不自动中断作业；
- 远程 Spark 集群提交不经过本地 SparkContext，不受该操作影响；
- 重建会释放上传节点 JAR 对应的类加载器，但 Metaspace 回收由 JVM GC 决定。若节点类已被打进
  `web:spark` 应用自身 classpath，仍需重启 `web:spark` 进程。

各模式都不会热替换正在运行的作业：旧作业继续使用启动时的版本，新版本只对之后启动的
调试或新提交作业生效。同一个运行中作业也不能同时加载两个同名的不同 JAR 版本。

调试执行时，BI 服务会按节点配置的 `jarId` 向文件服务换取带签名的临时下载地址，
并只覆盖本次调试执行配置中的 `jarURI`，不会改写流程配置或作业快照。临时地址默认
有效 6 小时，可通过 `fs.bi.jar.debug-expire` 调整，单位毫秒。

本地开发 `ext:spark` 节点时，可以不构建和上传 JAR：在“JAR作业”属性中开启
“本地类路径”，填写完整类名，例如
`com.example.MyTransformNode`。运行进程的 classpath 中存在该类时，
`JarNode` 会直接加载并执行。正式运行的节点仍应配置可被计算节点访问的 `jarURI`。

该本地执行接口只在 `dev`、`test` 环境通过本机回环地址开放，避免向普通导出
接口或远端请求泄露执行凭据。

JAR 文件本体通过文件服务保存到 `fs-bi` 桶，BI 服务数据库只保存文件标识、
对象路径、SHA-256、大小和节点元数据。上传时完成解析，之后列表检索直接查询数据库。
部署前需要预先创建 `fs-bi` 桶，并保证 BI 服务能够调用文件服务。

```yaml
fs:
  bi:
    jar:
      bucket: fs-bi
      public-base-url: http://127.0.0.1:7815
      max-size: 1073741824
      debug-expire: 21600000
```

`public-base-url` 必须是 Spark/Flink 计算节点可访问的 BI 地址。计算引擎请求
`/diagram/jar/download` 后，BI 服务会实时向文件服务换取带时效的下载地址并重定向。
因此 `fs.site.urls.file` 映射的文件服务地址也必须能被计算节点访问。

### Excel 文件读取

`ExcelSource` 既支持直接填写本地、HDFS、S3 等 Spark 可识别的路径，也支持通过
设计器上传 Excel 到文件服务。上传后的文件保存在 `fs-bi` 桶，流程配置只记录
`fileId`、文件名和大小，不把临时授权地址写入流程。

设计器通过以下接口管理可选 Excel：

- `POST /bi/diagram/excel/upload`：multipart 字段 `file`，支持 `.xls`、`.xlsx`
- `POST /bi/diagram/excel/list`：按 `keyword` 检索文件名，分页返回历史上传的 Excel
- `POST /bi/diagram/excel/delete`：删除指定 BI Excel 的文件对象和文件服务记录

正式运行、调度、恢复和调试时，BI 服务会按 `fileId` 向文件服务换取带签名的
远程下载地址，并只覆盖本次执行的 `path`。临时地址默认有效 6 小时，
计算节点必须能够访问 `fs.site.urls.file`。

删除前会校验文件所属存储桶和 `trace-identity`，避免误删其他业务文件。
已引用该 Excel 的节点不会自动改回远程路径，后续运行时会明确提示文件不可用。

```yaml
fs:
  bi:
    excel:
      bucket: fs-bi
      trace-identity: fs-bi-excel
      max-size: 104857600
      runtime-expire: 21600000
```

集群配置：

- `POST /bi/cluster/{info,list,save,delete,config,options,test}`

作业监控：

- `POST /bi/job/{info,list,delete,config,run,cancel,stop,restart,restore,sync,log}`
- `POST /bi/job/control/list` 返回服务端分页的管控任务列表，支持 `name`、`engine`、`clusterId` 筛选；
- `stop` 将任务移出流任务管控列表；活动实例会先尝试取消，已失败/丢失实例直接停止后续自动恢复；
- `restart` 默认按源运行的历史快照恢复；显式传 `latestDiagram=true` 才使用当前编排；
- `restore` 始终使用源运行快照、运行参数和最近检查点，并创建关联的新 Attempt；
- `list` 同时返回全局管控任务健康摘要 `deployments`，与分页运行历史分离；手动取消或移出管控的部署不会出现在该摘要中。

计算引擎（`web:flink` / `web:spark`）：

- `POST /bi/dag`：执行或提交作业；传入集群时按远程提交，未传入集群时本地执行，并支持 `debug`
- `POST /bi/cluster/test`：集群连通性测试
- `POST /bi/job/status`、`POST /bi/job/cancel`、`POST /bi/job/log`

Flink 作业运行日志按需从 REST 读取，不回写 `fs_bi_job`。日志范围支持
`jobmanager`、`taskmanager`、`all` 和 `stdout`。服务会从作业详情定位其使用的
TaskManager，汇总最后 100 KB 内容并返回 Flink Web UI 作业页和日志页链接；
`stdout` 用于查看 JobManager/TaskManager 的控制台输出，包括 Console Sink 数据。

## 监控与预警

- `JobMonitorService` 以 `desired_state=RUNNING` 的 Deployment 为管控列表，仅轮询这些部署当前关联的运行实例；
- 失败、丢失或异常退出的运行仍保留在管控列表，并由部署循环尝试重新拉起；
- 管控流任务不依赖旧 `auto_recover` 开关；`max_retry=0` 表示失败后不自动重试，直接保留异常等待人工介入；
- 手动取消/移出管控后不再查询远程状态，也不会被自动恢复；不在管控列表中的流任务不做监控处理；
- 远程实例明确返回 404 时记录为 `LOST`，不再把“实例不存在”和“集群不可达”都当作普通同步失败；
- 作业失败时通过 `AlarmService` 记录预警，并可选推送到 `fs.bi.monitor.webhook`；
- 流程启用 `auto_recover` 且未超过 `max_retry` 时，自动从失败运行的快照和最近检查点恢复（触发方式记为 `recover`）；
- 运行快照在提交前落库，远程作业名称包含本地 Attempt 标识；`request_id` 为提交幂等标识。

### 持久化检查点

流式编排可配置 `checkpoint_path` 和 `checkpoint_interval`。检查点目录必须位于 HDFS、S3、NFS
等持久化共享存储，不能使用 JobManager/Spark Driver 本地临时目录。

- Flink 通用流任务的检查点语义默认 `EXACTLY_ONCE`，高级参数可切换为 `AT_LEAST_ONCE`；
  降级会降低快照一致性，且不代表下游链路端到端 Exactly-Once；
- `checkpoint_enabled` 与 `checkpoint_path` 完全独立：关闭检查点时即使配置目录也不会创建或恢复检查点；
- Flink 检查点还支持 `checkpoint_mode`、`checkpoint_timeout`、`checkpoint_min_pause`、
  `checkpoint_max_concurrent`、`checkpoint_tolerable_failures`、
  `checkpoint_retention`、`checkpoint_unaligned`、`checkpoint_max_retained` 和
  `checkpoint_interval_during_backlog`；
- 默认超时 10 分钟、最小间隔 0、最大并发 1、容忍失败 0、最大保留 1；
  最小间隔大于 0 时最大并发会归一化为 1；
- Flink 重启提交支持 `--fromSavepoint`/REST `savepointPath`，监控会尽量回填最近完成检查点路径；
- Spark Structured Streaming 的 Kafka Sink 优先使用节点 `checkpoint`，否则使用编排级目录下的节点独立子目录；
- Kafka 节点的消费组提交策略只作用于当前 Flink Kafka Source；CDC Source 在检查点完成时
  推进可提交进度，PostgreSQL replication slot 等源端确认行为由具体连接器实现；
- 未配置持久化检查点时仍可按历史快照冷启动，但无法承诺从故障前状态继续。

已有数据库升级请执行 `docs/fs_bi_deployment_v1.sql`。该脚本会创建部署表、回填历史流式运行；
`request_id` 对旧记录保持为空，新提交使用唯一随机值，兼容滚动升级。
Flink 检查点高级字段使用独立增量脚本 `docs/fs_bi_checkpoint_options_v1.sql`。

## 定时调度

- `DiagramScheduleService` 周期性扫描启用调度的流程，按 `expression`（Spring Cron）触发提交；
- 同一流程存在运行中作业时跳过本次调度，避免重叠执行。

## 可配置项

```yaml
fs:
  bi:
    monitor:
      enabled: true
      interval: 60000        # 监控轮询间隔（毫秒）
      initialDelay: 30000
      staleTimeout: 180000   # 超过该时间未成功同步，活动部署标记为待同步
      webhook: ""            # 预警推送地址，留空仅记录日志
    schedule:
      enabled: true
      interval: 30000        # 调度扫描间隔（毫秒）
      initialDelay: 20000
```

## 权限与菜单

新增页面需要 RBAC 侧登记资源与菜单（命名遵循 `module:controller:action`）：

- 编排流程：`bi:diagram:*`
- 集群配置：`bi:cluster:*`
- 作业监控：`bi:job:*`

## 参考
- [Quick BI](https://space.bilibili.com/489439272/channel/detail?cid=152024)
- [DataV](https://www.bilibili.com/video/BV1Xi4y1s7R6)
- [TableAU](https://www.bilibili.com/video/BV1E4411B7ef)
``
