import DesignUtil from '@/utils/DesignUtil'

/**
 * 流批一体计算编排设计器配置。
 *
 * 节点数据格式与后端 DAGService 保持一致：
 * data = { index, name, icon, type, description, parallelism, kvConfigPrefix, options: {...} }
 */

const property = () => import('./Property.vue')
const jarProperty = () => import('./JarNodeProperty.vue')

/** 节点参数默认值构造器 */
const payload = (options: any = {}) => () => ({ parallelism: 1, kvConfigPrefix: '', options })

export const httpMethods = [
  { value: 'GET', label: 'GET' },
  { value: 'POST', label: 'POST' },
  { value: 'PUT', label: 'PUT' },
  { value: 'PATCH', label: 'PATCH' },
  { value: 'DELETE', label: 'DELETE' },
  { value: 'HEAD', label: 'HEAD' },
]

export const httpBodyTypes = [
  { value: 'none', label: '无请求体' },
  { value: 'json', label: 'JSON' },
  { value: 'xml', label: 'XML' },
  { value: 'raw', label: 'Raw' },
  { value: 'form-data', label: 'multipart/form-data' },
  { value: 'x-www-form-urlencoded', label: 'x-www-form-urlencoded' },
]

/**
 * support 描述节点支持的计算引擎与处理模式组合，如 { spark: ['batch'], flink: ['batch', 'stream'] }。
 *
 * 约定（与后端节点注册表保持一致）：
 * - spark：batch 与 stream 是两套实现，按实际存在的实现标注；
 * - flink：流批共用 DataStream API，数据源/转换按所属模式标注；
 * - 所有数据写入节点（sink）均完整支持 Spark/Flink 的 batch 与 stream；
 * - 未列出的引擎或模式会在组件面板中置灰，不可拖入画布。
 */
const directionOf = (type: string) => {
  if (type.endsWith('Source') || type.endsWith('Capture')) return 'source'
  if (type.endsWith('Sink')) return 'sink'
  if (type.endsWith('Config')) return 'config'
  return 'transform'
}

const widget = (type: string, label: string, title: string, icon: string, support: Record<string, string[]>, options: any = {}) => ({
  type, label, title, icon, shape: 'flow-node', support, direction: directionOf(type), options: payload(options), property,
})

/** 节点级配置引导，属性面板在参数上方展示 */
export const nodeGuides: any = {
  DatasourceConfig: {
    summary: '为下游 JAR 节点提供统一的数据源连接和连接池参数。本节点只输出配置，不产生数据流，也不直接创建数据库连接。',
    points: [
      '连接方式：把“数据源配置”节点的连线接到 JAR 节点左侧配置输入；它不会出现在 JAR 的数据输入源中。',
      '数据安全：编排只保存 datasourceId 和池参数；提交或调试时平台临时解析地址、账号和密码，不写回编排，也不会作为节点输出回传前端。',
      '支持类型：MySQL、Doris、PostgreSQL、达梦、MongoDB、Elasticsearch、Neo4j、Kafka 和 HTTP。不同类型会注入对应的 connection 字段。',
      'JAR 接收：给数据源配置节点起清晰名称（如“维表数据库”），外部 DAGNode 用 DatasourceConnectionPools.jdbc(configs, "维表数据库") 直接按节点名称获取；不要按 configs 下标读取。',
      '生命周期：连接池必须在 Flink RichFunction/ProcessFunction 的 open() 或 Spark 分区函数的 open() 中创建，在 close() 中关闭；不能在 DAGNode.configure()/process() 的 Driver 侧提前创建。',
      '连接池大小按每个 Flink 并行子任务或 Spark 分区/Executor 生效。数据库总连接数约等于节点并行度 × maximumPoolSize，再乘以同时运行的作业数。',
      '保活：JDBC 的 keepaliveTimeMs、maxLifetimeMs 应小于数据库或网络代理的空闲断连时间；MongoDB/Neo4j 映射官方连接池参数；Elasticsearch 主要使用服务地址、请求超时和最大连接数，不适用参数不会强行生效。',
    ],
    example: '将数据源配置节点命名为“维表数据库”，把它的配置连线接到 JAR 节点；CDC 数据连线仍单独接入 JAR。',
    exampleTitle: 'JAR 最简接入示例',
    exampleCode: `// 1. configure(configs...)：按配置节点名称获取数据源
JsonNode db = DatasourceConnectionPools.findDatasource(
    configs, "维表数据库");

// 2. 处理算子 open()：创建连接池
pool = DatasourceConnectionPools.jdbc(db);

// 3. 处理算子 process()：借连接查询并回填
pool.execute(con -> queryAndEnrich(con, rows));

// 4. 处理算子 close()：关闭连接池
pool.close();

// 只有一个数据源时，可一步创建：
// pool = DatasourceConnectionPools.jdbc(configs);`,
  },
  ExcelSource: {
    summary: '读取文件服务、本地或 Hadoop 文件系统中的 Excel，转换为 Spark Dataset。',
    points: [
      '可以上传 Excel 到文件服务，或从历史文件中选择；流程只保存文件标识，运行时自动生成远程访问链接。',
      '文件路径支持 file://、HDFS、S3 等 Spark 可识别的 Hadoop FileSystem 地址。',
      '工作表地址使用 Excel 名称加感叹号的形式，例如 \'Sheet1\'!；留空时读取第一个工作表。',
      'Excel 由 Driver 读取，适合配置导入、调试和中小规模数据；超大文件建议先转换为 Parquet 或 CSV。',
    ],
    example: '示例：选择文件存储中的 input.xlsx；未选择文件时可填写 path = file:///data/input.xlsx',
  },
  JDBCSource: {
    summary: '通过数据源读取关系型数据库。普通查询适合一般 SQL；游标分页适合大表、单次结果集过大或查询容易超时的场景。',
    points: [
      '普通查询在 Spark 与 Flink 下分别使用各自 JDBC 数据源；多配置遍历和游标分页目前只支持 Spark。游标分页按遍历字段固定升序逐页读取。',
      '游标字段按填写顺序生成复合键条件，必须非空、唯一且可排序，通常使用主键；建议为这些字段建立联合索引。',
      '起始位置（不含）用于增量续跑：按遍历字段名填写上次处理到的游标值，只读取严格位于其后的记录；复合游标必须提供全部字段的非空值，各值可用 #{参数路径} 带入。',
      '游标分页固定使用单分区，不能同时使用分区字段和分区数；普通查询的分区参数与游标字段含义不同。',
      '多配置遍历会先为每组参数替换 SQL 占位符，再按所选模式读取；各次结果的字段结构必须一致。',
    ],
    example: '示例：readMode=roll，rollFields=tenant_id,id，rollStartAfter={"tenant_id":"A","id":"#{lastId}"}，rollBatchSize=1000',
  },
  FilterTransform: {
    summary: '保留满足条件的记录。条件只作用于一个字段，多个条件请串联多个过滤节点，或使用 SQL 节点。',
    points: [
      '字段填写当前数据中的列名；Flink 的 JSON/CDC 数据可使用 after.status、user.name 等路径。',
      '等于、包含等字符串条件可设置是否区分大小写；数值比较请把值类型选为 number。',
      'IN 条件使用英文逗号分隔，例如 active,pending；IS_NULL / IS_NOT_NULL 无需填写比较值。',
    ],
    example: '示例：field = status，operator = EQ，value = active',
  },
  UnionTransform: {
    summary: '把所有直接上游数据按连线顺序合并成一个输出，不需要配置额外参数。',
    points: [
      '上游字段结构必须一致；列位置和类型不一致时，先使用字段映射或 SQL 节点对齐。',
      'Spark 与 Flink 的流处理和批处理均可使用。',
    ],
    example: '示例：两个 Kafka 读取节点同时连接到数据合并节点。',
  },
  KafkaSource: {
    summary: '从 Kafka 读取 JSON 消息。消费组和提交策略由 Kafka 节点独立配置，不受其他 Kafka/CDC 节点影响。',
    points: [
      'CHECKPOINT：Flink 检查点成功后提交消费组位移，适合与检查点恢复配合。',
      'AUTO：Kafka 客户端按本节点间隔自动提交，同时关闭 checkpoint offset 提交。',
      'NONE：Flink 内部仍保存 offset 用于状态恢复，但不向 Kafka 消费组提交。',
      '若希望新提交从消费组已提交位移开始，请把起始位置设为 committed；没有有效提交记录时任务可能启动失败。',
      'Spark 仍由 Structured Streaming checkpoint 管理消费位置，本组参数只在 Flink 引擎显示。',
    ],
    example: '读取位置选择 committed；消费组提交策略和间隔直接在当前 Kafka 节点配置。',
  },
  MySQLCapture: {
    summary: '通过 MySQL Binlog 捕获数据变更，启动位置和提交进度按当前 CDC 节点独立管理。',
    points: [
      '同一 MySQL 实例上的多个 CDC 任务必须使用不同 serverId，否则会发生 Binlog 读取冲突。',
      'startup 只影响首次启动位置；增量运行后的恢复位置主要随 Flink checkpoint 保存。',
      '需要跨作业恢复时，应在流程属性中配置持久化检查点目录；无检查点不能保证从上次进度续跑。',
    ],
    example: '示例：startup=latest，serverId 使用实例内唯一值，并启用持久化检查点。',
  },
  PostgreSQLCapture: {
    summary: '通过 PostgreSQL 逻辑复制捕获变更，复制槽和启动位置属于当前节点独立配置。',
    points: [
      'slotName 由当前任务独占；多个任务复用同名 slot 会互相抢占。',
      'checkpoint 完成会推进 logical replication LSN；长期无 checkpoint 可能造成服务端 WAL 堆积。',
      '需要跨作业恢复时必须使用持久化检查点，并确保复制槽未被其他任务删除或重建。',
    ],
    example: '示例：为任务设置唯一 slotName，pgoutput，并配置持久化检查点。',
  },
  MongoCapture: {
    summary: '通过 MongoDB Change Stream 捕获变更，启动模式和 resume token 进度属于当前节点独立配置。',
    points: [
      'startup 控制首次启动；后续 resume token 主要依赖 Flink checkpoint 状态。',
      'copyExisting 只控制是否复制存量数据，不会替代 checkpoint。',
      '需要跨作业恢复时应配置持久化检查点目录，并确保 Change Stream 历史记录仍在保留范围内。',
    ],
    example: '示例：startup=latest，copyExisting=false，并配置持久化检查点。',
  },
  ConvertTransform: {
    summary: '每条映射把来源字段写入目标字段，可选择是否保留原有字段。目标字段会排在输出前面。',
    points: [
      '连接上游数据节点和下游 JDBC 写入节点后，点击“读取连线字段”即可读取两侧字段名称与类型；属性面板的映射表会显示 anchor 和连接线。',
      '读取到的上下游字段结构和映射曲线会保存在节点配置中，重新打开编排后可直接恢复。',
      '来源字段留空时默认与目标字段同名；来源字段不存在时输出 null。',
      '类型留空时保持来源字段类型；字符串转数字等转换请明确选择目标类型。',
      'KEEP_SOURCE 保留未冲突的源字段，REMOVE_SOURCE 删除被引用的源字段，ONLY_TARGET 只保留映射结果，REMOVE_TARGET 仅删除同名目标字段。',
    ],
    example: '示例：输出字段 user_id，来源字段 after.id，类型 Long。',
  },
  WindowTransform: {
    summary: 'Flink 处理时间滚动窗口。达到最大条数或窗口时长到期时输出一个窗口批次信封。',
    points: [
      '分区字段留空时使用全局窗口；填写后会按字段值分组，每个分组独立计数和超时。',
      '最大条数用于低延迟触发，窗口时长是兜底触发时间，两者先到先触发。',
      '输出 JSON 字段：windowStart、windowEnd、windowKey、windowSize、timeMode、count、items。',
      '输出元素是一个窗口批次，不是 items 内的单条业务记录。普通过滤、字段映射和写入节点前应先连接“窗口展开”。',
      'Kafka 和控制台可以显式接收整个窗口信封；如果只是优化写入吞吐，建议移除窗口并直接使用 Sink 自身攒批。',
    ],
    example: '示例：CDC → 窗口收集（tenant_id，60 秒/100 条）→ 窗口展开 → 字段映射 → JDBC 写入。',
  },
  WindowUnwrapTransform: {
    summary: '把 WindowTransform 输出的窗口批次信封按 items 数组展开为逐条业务记录。',
    points: [
      '“窗口展开”中的展开指拆开 items 数组，不是扩大窗口时间范围或增大窗口容量。',
      '输入必须是包含 items 数组的窗口信封；一条信封会输出 0～N 条记录，items 为空时不输出数据。',
      '对象元素保持原有字段结构；非对象元素使用 value 字段包装。',
      '可选把窗口起止时间、windowKey、count 等信息附加到每条记录；前缀用于避免与业务字段重名。',
      '同名业务字段优先，附加窗口信息不会覆盖 items 中已有字段。',
    ],
    example: '示例：WindowTransform → 窗口展开（不附加元数据）→ 条件过滤 → JDBCSink。',
  },
  AggregateTransform: {
    summary: '按分组字段执行聚合表达式。分组字段会自动加入输出，无需在聚合表达式里重复选择。',
    points: [
      '分组字段使用英文逗号分隔；留空表示对全部数据做一次聚合。',
      '聚合表达式使用当前引擎支持的 SQL 语法，例如 count(*) AS total、sum(amount) AS amount_total。',
    ],
    example: '示例：groupBy = category,status，aggregations = count(*) AS total,sum(amount) AS amount_total',
  },
  SortTransform: {
    summary: '按照其中一个字段对批处理结果排序。',
    points: [
      '字段填写当前数据中的列名；需要多字段排序时请使用 SQL 节点。',
      '流处理没有确定的全量终点，因此该节点只在批处理模式开放。',
    ],
  },
  LimitTransform: {
    summary: '截取批处理结果的前 N 行，不保证业务意义上的“最新”或“最大”，需要顺序时请先连接排序节点。',
    points: [
      '返回行数必须大于 0。',
      '该节点只在批处理模式开放。',
    ],
  },
  Neo4jSink: {
    summary: '按批大小或刷新超时触发 Cypher 写入，当前批次数据通过 $rows 参数传入。',
    points: [
      '默认语句会为每条记录创建 Record 节点，正式使用时建议按业务主键改为 MERGE，避免重复写入。',
      '语句必须使用 $rows 接收当前批次，例如：UNWIND $rows AS row MERGE (n:Person {id: row.id}) SET n += row。',
      '必填字段用于在写入前检查上游列；允许写入字段为空时保留全部列。',
    ],
    example: '示例：UNWIND $rows AS row MERGE (n:Person {id: row.id}) SET n += row',
  },
  APIConfig: {
    summary: '调用远端 HTTP 接口并提取 JSON 数据作为 DAG 配置，供下游节点通过参数前缀或 #{参数路径} 引用。',
    points: [
      '请求支持 GET/POST/PUT/PATCH/DELETE/HEAD，查询参数和请求头按键值配置，请求体支持 JSON、XML、Raw 和表单。',
      '校验字段留空时不校验业务状态；数据字段支持 data、result.list、/data/items/0 等对象路径。',
      'HTTP 状态码 2xx/3xx 视为请求成功；接口返回非 JSON 或数据字段不存在时配置节点会明确失败。',
    ],
    example: '示例：method=GET，dataField=data，下游节点参数前缀填写 config',
  },
  HttpSource: {
    summary: '请求远端 HTTP JSON 接口，将 dataField 指定的数组或对象转换为批处理 Dataset/DataStream。',
    points: [
      '响应可以是记录数组、单个对象，或通过数据字段提取的嵌套数组；标量和空响应会使用 value 字段。',
      '查询参数、请求头、请求体、超时和 SSL 校验与远端接口配置节点一致。',
      'HTTP 读取是有界批处理，当前支持 Spark/Flink 的 batch 模式；流式场景请使用 Kafka 或 CDC 节点。',
      '读取行数用于限制转换的记录数量，节点调试时还会自动应用调试预览上限。',
    ],
    example: '示例：GET https://api.example.com/orders，dataField=data.list，读取行数=1000',
  },
  HttpSink: {
    summary: '将上游数据作为 JSON 请求体写入远端 HTTP 接口，支持逐条提交或按批次提交。',
    points: [
      '逐条提交时每条上游记录发送一次请求；批量提交时达到批大小或等待超过刷新超时后，将当前记录组成 JSON 数组发送。',
      '包装字段留空时请求体直接为记录/数组；填写后请求体为 {"包装字段": 记录或数组}。',
      '写入节点仍可配置查询参数、请求头和超时；SSL 校验、重试次数与响应校验对所有请求生效。',
      '响应校验字段和数据字段均可留空。配置后会校验接口返回值，并在响应体中提取对应数据。',
      '重试会重新发送当前批次；非幂等接口请谨慎设置重试次数，或由接口按请求标识去重。',
    ],
    example: '示例：POST https://api.example.com/orders，逐条提交，失败重试 2 次',
  },
}

/** 节点参数编辑字段，Property.vue 依据节点类型渲染 */
export const fields: any = {
  DatasourceConfig: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource',
      datasourceTypes: ['mysql', 'doris', 'postgresql', 'dameng', 'mongodb', 'elasticsearch', 'neo4j', 'kafka', 'http'],
      placeholder: '输入名称检索数据源',
      help: '只保存数据源标识；实际连接参数由平台在提交或调试时临时注入。',
    },
    {
      key: 'maximumPoolSize', label: '最大连接数', component: 'number',
      help: '每个 Flink 子任务或 Spark 分区/Executor 使用的最大连接数，需结合并行度评估数据库总连接上限。',
    },
    { key: 'minimumIdle', label: '最小空闲连接', component: 'number' },
    {
      key: 'connectionTimeoutMs', label: '获取连接超时(ms)', component: 'number',
      help: '从连接池获取连接的最长等待时间。',
    },
    {
      key: 'validationTimeoutMs', label: '连接校验超时(ms)', component: 'number',
      help: 'JDBC 连接有效性检查的超时时间。',
    },
    {
      key: 'idleTimeoutMs', label: '空闲回收时间(ms)', component: 'number',
      help: '0 表示按客户端默认策略；设置时应小于最大生命周期。',
    },
    {
      key: 'maxLifetimeMs', label: '连接最大生命周期(ms)', component: 'number',
      help: '应小于数据库、负载均衡或防火墙的空闲断连时间；0 表示不主动按生命周期淘汰。',
    },
    {
      key: 'keepaliveTimeMs', label: '连接保活间隔(ms)', component: 'number',
      help: '仅对支持空闲保活的 JDBC 池生效，必须小于最大生命周期；0 表示使用周期淘汰而不额外探测。',
    },
    {
      key: 'leakDetectionThresholdMs', label: '连接泄漏检测(ms)', component: 'number',
      help: '0 表示关闭；建议仅在排查连接未归还问题时临时设置。',
    },
  ],
  ExcelSource: [
    {
      key: 'path', label: 'Excel文件', component: 'textarea',
      autosize: { minRows: 1, maxRows: 4 },
      placeholder: '未选择文件存储时，可填写 file:///data/input.xlsx 或 hdfs:///data/input.xlsx',
    },
    {
      key: 'dataAddress', label: '工作表', placeholder: "'Sheet1'!",
    },
    {
      key: 'header', label: '首行为表头', component: 'switch',
    },
    {
      key: 'headerRow', label: '表头行号', component: 'number', placeholder: '留空使用第一行',
    },
    {
      key: 'limit', label: '读取行数', component: 'number', placeholder: '0 表示不限制',
    },
    {
      key: 'maxRows', label: '最大行数', component: 'number', placeholder: '默认 100000',
    },
    {
      key: 'maxColumns', label: '最大列数', component: 'number', placeholder: '默认 1024',
    },
    {
      key: 'maxBytes', label: '最大文件字节数', component: 'number', placeholder: '默认 104857600',
    },
  ],
  JDBCSource: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['mysql', 'doris', 'postgresql', 'dameng'],
      placeholder: '输入名称检索数据源', clearOptions: ['url', 'driver', 'username', 'password'],
    },
    {
      key: 'sql', label: '查询语句', component: 'sql', dialect: 'sql',
      placeholder: '点击“获取表名”选择数据表并生成查询，或直接输入 SQL',
      help: '可使用 #{参数路径} 引用上游配置，字符串参数需保留引号；Spark 多配置遍历时每组参数分别生成一次查询。',
    },
    {
      key: 'readMode', label: '读取模式', component: 'buttonGroup', engines: ['spark'],
      options: [
        { value: 'query', label: '普通查询' },
        { value: 'roll', label: '游标分页' },
      ],
      help: '普通查询使用 Spark 原生 jdbc；游标分页按遍历字段固定升序逐页读取，固定单分区且不能设置分区字段或分区数。',
    },
    {
      key: 'rollFields', label: '遍历字段', engines: ['spark'],
      placeholder: '例如 tenant_id,id',
      showIf: (options: any) => options.readMode === 'roll',
      help: '必填，多个字段用英文逗号分隔且不能重复，必须存在于查询结果。字段顺序决定游标条件，应唯一、非空、可排序并建立联合索引，通常使用主键。',
    },
    {
      key: 'rollStartAfter', label: '起始位置（不含）', component: 'json', engines: ['spark'],
      placeholder: '例如 {"tenant_id":"A","id":100}；留空从头读取',
      showIf: (options: any) => options.readMode === 'roll',
      help: '可选，用于增量续跑。按遍历字段名填写上次处理到的值，只读取严格位于该位置之后的记录。复合游标必须填写全部遍历字段；各值可使用 "#{参数路径}" 引用上游参数。',
    },
    {
      key: 'rollBatchSize', label: '每页条数', component: 'number', engines: ['spark'], min: 1,
      placeholder: '默认 1000',
      showIf: (options: any) => options.readMode === 'roll',
      help: '每页读取条数。过小会增加查询次数，过大则可能放大数据库读取压力，默认 1000。',
    },
    {
      key: 'fetchSize', label: '抓取条数', component: 'number',
      help: 'JDBC ResultSet 的单次抓取条数；0 使用驱动默认值，与游标分页的每页条数不同。',
    },
    {
      key: 'partitionColumn', label: '分区字段', engines: ['spark'],
      showIf: (options: any) => options.readMode !== 'roll',
      help: '普通查询专用的 Spark 并行分区字段，不是游标分页字段；填写后需同时填写下界、上界和分区数。',
    },
    {
      key: 'lowerBound', label: '下界', engines: ['spark'],
      showIf: (options: any) => options.readMode !== 'roll',
    },
    {
      key: 'upperBound', label: '上界', engines: ['spark'],
      showIf: (options: any) => options.readMode !== 'roll',
    },
    {
      key: 'numPartitions', label: '分区数', component: 'number', engines: ['spark'], min: 1,
      showIf: (options: any) => options.readMode !== 'roll',
      help: '与分区字段、下界和上界一起使用，表示普通查询的 Spark 并行读取分区数量。',
    },
    {
      key: 'iterable', label: '多配置遍历', component: 'switch', engines: ['spark'],
      help: '开启后遍历上游数组中的每个元素并分别查询，再将结果纵向合并；使用带外层键的参数时，应把参数前缀指向数组字段。',
    },
  ],
  MongoSource: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['mongodb'],
      placeholder: '输入名称检索数据源', clearOptions: ['hosts', 'username', 'password', 'database'],
    },
    {
      key: 'database', label: '数据库',
      placeholder: '可手动填写；通过“获取集合”选择时自动回填',
    },
    {
      key: 'collection', label: '集合', component: 'resource', resourceLabel: '集合',
      resourceDatabaseField: 'database', resourceDatabaseFilter: true,
    },
    { key: 'pipeline', label: '聚合管道', component: 'json' },
  ],
  ElasticsearchSource: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['elasticsearch'],
      placeholder: '输入名称检索数据源', clearOptions: ['nodes', 'servers', 'username', 'password'],
    },
    { key: 'collection', label: '索引', component: 'resource', resourceLabel: '索引', placeholder: 'index 或 index-*' },
    { key: 'query', label: '查询DSL', component: 'json', placeholder: '{"query":{"match_all":{}}}' },
    { key: 'sourceFields', label: '返回字段', placeholder: 'name,status；为空返回全部字段' },
    { key: 'limit', label: '读取条数', component: 'number', placeholder: '0 表示不限制' },
  ],
  Neo4jSource: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['neo4j'],
      placeholder: '输入名称检索数据源', clearOptions: ['uri', 'username', 'password', 'database'],
    },
    { key: 'cypher', label: 'Cypher查询', component: 'textarea', placeholder: 'MATCH (n:Person) RETURN n' },
    { key: 'params', label: '查询参数', component: 'json', placeholder: '{"name":"张三"}' },
    { key: 'limit', label: '读取条数', component: 'number', placeholder: '0 表示不限制' },
  ],
  KafkaSource: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['kafka'],
      placeholder: '输入名称检索Kafka数据源',
      clearOptions: ['servers', 'bootstrap', 'securityProtocol', 'saslMechanism', 'saslJaasConfig', 'consumerProperties'],
    },
    { key: 'topic', label: '主题', component: 'resource', resourceLabel: '主题' },
    {
      key: 'groupId', label: '消费组',
      help: '生产环境建议显式设置；留空时 Flink 会按流程、集群和节点生成稳定的默认消费组。',
    },
    {
      key: 'offset', label: '起始位置(简)', component: 'select', engines: ['flink'],
      options: ['latest', 'earliest', 'committed'],
    },
    {
      key: 'offset', label: '起始位置(简)', component: 'select', engines: ['spark'],
      options: ['latest', 'earliest'],
    },
    {
      key: 'startingOffsets', label: '起始位置(高级)', engines: ['flink'],
      placeholder: 'earliest / latest / committed / timestamp:毫秒 / {"topic":{"0":100}}',
    },
    {
      key: 'startingOffsets', label: '起始位置(高级)', engines: ['spark'],
      placeholder: 'earliest / latest / {"topic":{"0":100}}',
    },
    {
      key: 'commitMode', label: '消费组提交策略', component: 'select',
      engines: ['flink'], models: ['stream'],
      options: [
        { value: 'CHECKPOINT', label: '检查点成功后提交' },
        { value: 'AUTO', label: 'Kafka 自动提交' },
        { value: 'NONE', label: '不提交消费组位移' },
      ],
      help: '只控制当前 Kafka Source；CHECKPOINT 模式要求任务级检查点已启用。',
    },
    {
      key: 'autoCommitInterval', label: '自动提交间隔(ms)', component: 'number',
      engines: ['flink'], models: ['stream'],
      placeholder: '默认 5000', showIf: (options: any) => options.commitMode === 'AUTO',
      help: '仅在 Kafka 自动提交模式生效，最小按 5000ms 处理。',
    },
    {
      key: 'endingOffsets', label: '批量结束位置', models: ['batch'],
      placeholder: 'latest / {"topic":{"0":200}}',
    },
  ],
  MySQLCapture: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['mysql'],
      placeholder: '输入名称检索数据源', clearOptions: ['hostname', 'port', 'username', 'password', 'database', 'databaseList'],
    },
    { key: 'databaseList', label: '数据库/正则', placeholder: '多个值用换行分隔；留空使用数据源数据库' },
    {
      key: 'tableList', label: '表/正则', component: 'resource', resourceLabel: '表',
      resourceDatabaseField: 'databaseList',
      placeholder: 'db\\.table 或 .*',
    },
    { key: 'startup', label: '启动位置', placeholder: 'latest / initial / earliest / specific:文件,位置 / timestamp:毫秒' },
    { key: 'serverId', label: 'Server ID', placeholder: '多个CDC任务需使用不同ID' },
    { key: 'timeZone', label: '服务端时区', placeholder: 'Asia/Shanghai' },
    { key: 'includeSchema', label: '输出Schema', component: 'switch' },
    { key: 'includeSchemaChanges', label: '输出结构变更', component: 'switch' },
    { key: 'scanNewlyAddedTable', label: '扫描新增表', component: 'switch' },
    { key: 'poolSize', label: '连接池大小', component: 'number' },
    { key: 'fetchSize', label: '抓取条数', component: 'number' },
    { key: 'splitSize', label: '分片大小', component: 'number' },
    { key: 'connectTimeout', label: '连接超时(ms)', component: 'number' },
    { key: 'jdbcProperties', label: 'JDBC参数', component: 'json', placeholder: '{"useSSL":"false"}' },
    { key: 'debeziumProperties', label: 'Debezium参数', component: 'json', placeholder: '{"decimal.handling.mode":"string"}' },
  ],
  PostgreSQLCapture: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['postgresql'],
      placeholder: '输入名称检索数据源', clearOptions: ['hostname', 'port', 'username', 'password', 'database'],
    },
    { key: 'database', label: '数据库', placeholder: '未选数据源时填写' },
    { key: 'schemaList', label: 'Schema/正则', placeholder: 'public；多个值用换行分隔' },
    {
      key: 'tableList', label: '表/正则', component: 'resource', resourceLabel: '表',
      resourceDatabaseField: 'database', resourceDatabaseFilter: true,
      placeholder: 'schema.table 或 .*',
    },
    { key: 'startup', label: '启动位置', component: 'select', options: ['latest', 'initial', 'earliest'] },
    { key: 'slotName', label: '复制槽', placeholder: '留空按节点ID自动生成' },
    { key: 'decodingPluginName', label: '解码插件', component: 'select', options: ['pgoutput', 'decoderbufs'] },
    { key: 'includeSchema', label: '输出Schema', component: 'switch' },
    { key: 'debeziumProperties', label: 'Debezium参数', component: 'json', placeholder: '{"snapshot.mode":"initial"}' },
  ],
  MongoCapture: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['mongodb'],
      placeholder: '输入名称检索数据源', clearOptions: ['hosts', 'username', 'password', 'databaseList', 'connectionOptions'],
    },
    { key: 'databaseList', label: '数据库/正则', placeholder: '多个值用换行分隔；留空使用数据源数据库' },
    {
      key: 'collectionList', label: '集合/正则', component: 'resource', resourceLabel: '集合',
      resourceDatabaseField: 'databaseList',
      placeholder: '.*',
    },
    { key: 'startup', label: '启动位置', component: 'select', options: ['latest', 'initial', 'earliest', 'committed'] },
    { key: 'copyExisting', label: '复制存量数据', component: 'switch' },
    { key: 'scanFullChangelog', label: '扫描完整变更日志', component: 'switch' },
    { key: 'includeSchema', label: '输出Schema', component: 'switch' },
    { key: 'batchSize', label: '批大小', component: 'number' },
    { key: 'pollAwaitTimeMillis', label: '轮询等待(ms)', component: 'number' },
    { key: 'pollMaxBatchSize', label: '轮询最大批大小', component: 'number' },
    { key: 'heartbeatIntervalMillis', label: '心跳间隔(ms)', component: 'number' },
  ],
  SQLTransform: [
    {
      key: 'sql', label: 'SQL语句', component: 'sql', dialect: 'spark',
      placeholder: 'SELECT * FROM `上游节点名称` WHERE ...',
    },
  ],
  FilterTransform: [
    {
      key: 'field', label: '过滤字段', placeholder: '如 status；Flink流式CDC可使用 after.status',
      help: '填写当前数据中的列名或 JSON 点路径。',
    },
    {
      key: 'operator', label: '条件', component: 'select',
      options: [
        { value: 'EQ', label: '等于 (=)' },
        { value: 'NE', label: '不等于 (≠)' },
        { value: 'GT', label: '大于 (>)' },
        { value: 'GE', label: '大于等于 (≥)' },
        { value: 'LT', label: '小于 (<)' },
        { value: 'LE', label: '小于等于 (≤)' },
        { value: 'IN', label: '属于列表 (IN)' },
        { value: 'CONTAINS', label: '包含' },
        { value: 'STARTS_WITH', label: '以指定文本开头' },
        { value: 'ENDS_WITH', label: '以指定文本结尾' },
        { value: 'REGEX', label: '正则匹配' },
        { value: 'IS_NULL', label: '为空' },
        { value: 'IS_NOT_NULL', label: '不为空' },
      ],
      help: 'IN 使用英文逗号分隔多个值；为空类条件不需要比较值。',
    },
    {
      key: 'value', label: '比较值', placeholder: '如 active、100 或 active,pending',
      help: 'IS_NULL / IS_NOT_NULL 可以留空；其他条件需要填写期望值。',
    },
    {
      key: 'valueType', label: '值类型', component: 'select',
      options: [
        { value: 'string', label: '字符串' },
        { value: 'number', label: '数值' },
        { value: 'boolean', label: '布尔值' },
      ],
      help: '决定比较值的解析方式；数值比较请选择“数值”。',
    },
    {
      key: 'caseSensitive', label: '区分大小写', component: 'switch',
      help: '仅对字符串条件和正则表达式生效。',
    },
  ],
  AggregateTransform: [
    {
      key: 'groupBy', label: '分组字段', placeholder: '如 category,status；留空表示不分组',
      help: '使用英文逗号分隔字段名，分组字段会自动出现在输出中。',
    },
    {
      key: 'aggregations', label: '聚合表达式', component: 'textarea',
      placeholder: '如 count(*) AS total,sum(amount) AS amount_total',
      help: '填写当前 Spark/Flink SQL 引擎支持的聚合表达式，多个表达式用英文逗号分隔。',
    },
  ],
  SortTransform: [
    {
      key: 'field', label: '排序字段', placeholder: '如 created_at',
      help: '仅支持一个顶层字段，多字段排序请使用 SQL 节点。',
    },
    {
      key: 'direction', label: '排序方向', component: 'select',
      options: [{ value: 'ASC', label: '升序（小到大）' }, { value: 'DESC', label: '降序（大到小）' }],
    },
  ],
  LimitTransform: [
    {
      key: 'limit', label: '返回行数', component: 'number', placeholder: '必须大于0',
      help: '只截取前 N 行；需要明确“最新 N 行”时，请先连接排序节点。',
    },
  ],
  WindowTransform: [
    {
      key: 'keyField', label: '分区字段', placeholder: '留空使用全局窗口；如 tenant_id',
      help: '填写后按字段值分组，每个分组独立计数和超时；JSON 数据支持点路径。',
    },
    {
      key: 'windowSeconds', label: '窗口时长(秒)', component: 'number', placeholder: '如 60',
      help: '窗口到期时兜底触发，必须大于 0。',
    },
    {
      key: 'maxCount', label: '最大条数', component: 'number', placeholder: '如 100',
      help: '达到条数时提前触发，必须大于 0；与窗口时长先到先触发。',
    },
  ],
  WindowUnwrapTransform: [
    {
      key: 'includeMetadata', label: '附加窗口信息', component: 'switch',
      help: '开启后，为每条展开后的记录增加 windowStart、windowEnd、windowKey、count 等字段。',
    },
    {
      key: 'metadataPrefix', label: '窗口字段前缀',
      placeholder: '__window_',
      showIf: (options: any) => Boolean(options?.includeMetadata),
      help: '例如前缀 __window_ 会生成 __window_windowStart、__window_count；与业务字段重名时保留业务字段。',
    },
  ],
  ConvertTransform: [
    {
      key: 'mode', label: '源字段处理', component: 'select',
      options: [
        { value: 'KEEP_SOURCE', label: '保留源字段（目标字段覆盖）' },
        { value: 'REMOVE_SOURCE', label: '删除被引用源字段' },
        { value: 'ONLY_TARGET', label: '仅保留目标字段' },
        { value: 'REMOVE_TARGET', label: '仅删除同名源字段' },
      ],
      help: '默认保留未与目标字段冲突的源字段。',
    },
    {
      key: 'items', label: '字段映射', component: 'mapping',
      help: '按行添加目标字段、来源字段和目标类型；来源字段留空时默认与目标同名。',
    },
  ],
  JSONStringifyTransform: [
    {
      key: 'fields', label: '字段列表', component: 'json',
      placeholder: '["id","name"]；留空表示输出全部字段',
      help: '填写字段名数组；也兼容 id,name 这样的英文逗号分隔文本。',
    },
  ],
  ConsoleSink: [
    { key: 'echoConfig', label: '输出配置', component: 'switch' },
  ],
  JDBCSink: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['mysql', 'doris', 'postgresql', 'dameng'],
      placeholder: '输入名称检索数据源', clearOptions: ['url', 'driver', 'username', 'password'],
    },
    { key: 'table', label: '目标表', component: 'resource', resourceLabel: '表名', placeholder: 'schema.table' },
    { key: 'mode', label: '写入模式', component: 'select', options: ['append', 'overwrite', 'upsert'] },
    { key: 'keyFields', label: '主键字段', placeholder: 'domain,path' },
    { key: 'updateExclude', label: '不更新字段', placeholder: 'created_time' },
    { key: 'batchSize', label: '批大小', component: 'number' },
    {
      key: 'flushInterval', label: '刷新超时(ms)', component: 'number', engines: ['flink'],
      help: '达到批大小立即提交；不足一批时，从首条记录进入缓冲起超过该时间也会提交。',
    },
  ],
  MongoSink: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['mongodb'],
      placeholder: '输入名称检索数据源', clearOptions: ['hosts', 'username', 'password', 'database'],
    },
    {
      key: 'database', label: '数据库',
      placeholder: '可手动填写；通过“获取集合”选择时自动回填',
    },
    {
      key: 'collection', label: '集合', component: 'resource', resourceLabel: '集合',
      resourceDatabaseField: 'database', resourceDatabaseFilter: true,
    },
    {
      key: 'operationType', label: '写入操作', component: 'select',
      options: ['replace', 'insert', 'update'],
      help: 'update/replace 通常需要 idFieldList；批量大小控制每次提交的记录数。',
    },
    { key: 'idFieldList', label: '主键字段', placeholder: '多个字段用英文逗号分隔' },
    { key: 'batchSize', label: '批大小', component: 'number' },
    {
      key: 'flushInterval', label: '刷新超时(ms)', component: 'number', engines: ['flink'],
      help: '达到批大小立即提交；不足一批时，从首条记录进入缓冲起超过该时间也会提交。',
    },
  ],
  Neo4jSink: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['neo4j'],
      placeholder: '输入名称检索数据源', clearOptions: ['uri', 'username', 'password', 'database'],
    },
    {
      key: 'cypher', label: '写入Cypher', component: 'textarea',
      placeholder: 'UNWIND $rows AS row\nMERGE (n:Person {id: row.id})\nSET n += row',
      help: '必须使用 $rows 接收当前批次；默认创建语句可按业务主键改为 MERGE。',
    },
    { key: 'batchSize', label: '批大小', component: 'number' },
    {
      key: 'flushInterval', label: '刷新超时(ms)', component: 'number', engines: ['flink'],
      help: '达到批大小立即提交；不足一批时，从首条记录进入缓冲起超过该时间也会提交。',
    },
    { key: 'requiredFields', label: '必填字段', component: 'json', placeholder: '["id","name"]' },
    { key: 'allowedFields', label: '允许写入字段', component: 'json', placeholder: '["id","name","status"]' },
  ],
  OntologySource: [
    {
      key: 'datasourceId', label: 'Neo4j数据源', component: 'datasource', datasourceTypes: ['neo4j'],
      placeholder: '输入名称检索数据源', clearOptions: ['uri', 'username', 'password', 'database'],
    },
    { key: 'ontologyId', label: '知识图谱', component: 'ontology', placeholder: '输入名称检索本体' },
    { key: 'entityLabel', label: '本体实体', component: 'ontologyEntity', placeholder: '选择本体内实体' },
    { key: 'filters', label: '属性过滤', component: 'json', placeholder: '{"status":"active"}' },
    { key: 'orderField', label: '排序字段', placeholder: '本体内定义的属性名' },
    { key: 'orderDirection', label: '排序方向', component: 'select', options: ['ASC', 'DESC'] },
    { key: 'limit', label: '读取条数', component: 'number', placeholder: '0 表示不限制' },
  ],
  OntologySink: [
    {
      key: 'datasourceId', label: 'Neo4j数据源', component: 'datasource', datasourceTypes: ['neo4j'],
      placeholder: '输入名称检索数据源', clearOptions: ['uri', 'username', 'password', 'database'],
    },
    { key: 'ontologyId', label: '知识图谱', component: 'ontology', placeholder: '输入名称检索本体' },
    { key: 'entityLabel', label: '本体实体', component: 'ontologyEntity', placeholder: '选择本体内实体' },
    { key: 'batchSize', label: '批大小', component: 'number' },
    {
      key: 'flushInterval', label: '刷新超时(ms)', component: 'number', engines: ['flink'],
      help: '达到批大小立即提交；不足一批时，从首条记录进入缓冲起超过该时间也会提交。',
    },
  ],
  ElasticsearchSink: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['elasticsearch'],
      placeholder: '输入名称检索数据源', clearOptions: ['nodes', 'servers', 'username', 'password'],
    },
    { key: 'collection', label: '索引', component: 'resource', resourceLabel: '索引' },
    { key: 'tableField', label: '动态索引字段', engines: ['flink'], placeholder: '消息JSON中的字段名' },
    { key: 'idField', label: '主键字段' },
    {
      key: 'mode', label: '写入模式', component: 'select',
      options: ['index', 'create', 'update', 'upsert'],
      help: 'create/update/upsert 必须填写主键字段；index 可按主键覆盖或自动生成文档 ID。',
    },
    { key: 'batchSize', label: '批大小', component: 'number' },
    {
      key: 'flushInterval', label: '刷新超时(ms)', component: 'number', engines: ['flink'],
      placeholder: '0 使用连接器默认值',
    },
  ],
  KafkaSink: [
    {
      key: 'datasourceId', label: '数据源', component: 'datasource', datasourceTypes: ['kafka'],
      placeholder: '输入名称检索Kafka数据源',
      clearOptions: ['servers', 'bootstrap', 'securityProtocol', 'saslMechanism', 'saslJaasConfig', 'producerProperties'],
    },
    { key: 'topic', label: '主题', component: 'resource', resourceLabel: '主题' },
    {
      key: 'checkpoint', label: 'Spark流检查点', engines: ['spark'], models: ['stream'],
      placeholder: '留空自动按流程、集群和节点生成',
    },
    { key: 'topicKey', label: '动态主题字段', placeholder: '消息JSON中的字段名（Spark/Flink）' },
    { key: 'partitionKey', label: '动态分区字段', engines: ['flink'], placeholder: '消息JSON中的字段名' },
    { key: 'messageField', label: '消息字段', placeholder: '默认读取 message' },
    {
      key: 'semantic', label: 'Flink投递语义', component: 'select',
      engines: ['flink'], models: ['stream'], options: ['NONE', 'AT_LEAST_ONCE', 'EXACTLY_ONCE'],
      help: 'EXACTLY_ONCE 要求任务启用检查点且检查点语义同样为 EXACTLY_ONCE。',
    },
  ],
  APIConfig: [
    { key: 'url', label: '接口地址' },
    { key: 'checkField', label: '校验字段', placeholder: 'code' },
    { key: 'checkValue', label: '校验取值', placeholder: '0' },
    { key: 'dataField', label: '数据字段', placeholder: 'data' },
  ],
  DateGenerateConfig: [
    { key: 'arg', label: '参数名称' },
    { key: 'datetime', label: '日期时间', placeholder: '为空时取当前时间戳' },
    { key: 'pattern', label: '格式', component: 'select', options: ['yyyy-MM-dd HH:mm:ss', 'yyyy-MM-dd', 'yyyyMMdd'] },
    { key: 'timezone', label: '时区', component: 'timezone' },
    { key: 'locale', label: '区域', component: 'locale' },
  ],
  JSONConfig: [
    { key: 'json', label: 'JSON内容', component: 'json', placeholder: '{}' },
  ],
  MergeConfig: [
    { key: 'mergeType', label: '合并方式', component: 'select', options: ['map', 'array'] },
    { key: 'arg', label: '参数名称' },
    { key: 'echoPrefix', label: '输出前缀' },
  ],
  NumberGenerateConfig: [
    { key: 'start', label: '起始值', component: 'number' },
    { key: 'step', label: '步长', component: 'number' },
    { key: 'end', label: '结束值', component: 'number' },
    { key: 'divisor', label: '除数', component: 'number' },
    { key: 'inner', label: '内层参数' },
    { key: 'outer', label: '外层参数' },
  ],
  CalendarOffsetConfig: [
    { key: 'arg', label: '参数名称' },
    { key: 'reference', label: '引用参数' },
    { key: 'method', label: '操作', component: 'select', options: ['set', 'add'] },
    { key: 'field', label: '日历字段', component: 'number' },
    { key: 'value', label: '变更值', component: 'number' },
    { key: 'offset', label: '偏移量', component: 'number' },
    { key: 'timezone', label: '时区', component: 'timezone' },
    { key: 'locale', label: '区域', component: 'locale' },
  ],
  DateFormatConfig: [
    { key: 'arg', label: '参数名称' },
    { key: 'reference', label: '引用参数' },
    { key: 'pattern', label: '格式', placeholder: 'yyyy-MM-dd HH:mm:ss' },
    { key: 'timezone', label: '时区', component: 'timezone' },
    { key: 'locale', label: '区域', component: 'locale' },
  ],
}

const widgets = [{
  name: '数据读取',
  children: [
    widget('ExcelSource', 'Excel读取', '读取Excel并转换为Dataset', 'basic.excel', { spark: ['batch'] }, {
      path: '', dataAddress: '', header: true, limit: 0,
      maxRows: 100000, maxColumns: 1024, maxBytes: 104857600,
    }),
    widget('HttpSource', 'HTTP读取', '请求远端HTTP接口并读取JSON数据', 'flow.config', { spark: ['batch'], flink: ['batch'] }, {
      url: '', method: 'GET', params: {}, headers: {},
      body: { type: 'none', content: '', form: {} },
      timeout: 30, sslVerify: true, checkField: 'code', checkValue: '0',
      dataField: 'data', limit: 0,
    }),
    widget('JDBCSource', '数据库读取', '关系型数据库读取', 'basic.database', { spark: ['batch'], flink: ['batch'] }, {
      datasourceId: undefined, sql: '', readMode: 'query', rollFields: '', rollStartAfter: '', rollBatchSize: 1000, fetchSize: 0,
      partitionColumn: '', lowerBound: '', upperBound: '', numPartitions: 0, iterable: false,
    }),
    widget('MongoSource', 'MongoDB读取', 'MongoDB读取', 'basic.mongodb', { spark: ['batch'] }, {
      datasourceId: undefined, database: '', collection: '', pipeline: '',
    }),
    widget('ElasticsearchSource', 'Elasticsearch读取', 'Elasticsearch索引读取', 'basic.elasticsearch', { spark: ['batch'] }, {
      datasourceId: undefined, collection: '', query: '{"query":{"match_all":{}}}', sourceFields: '', limit: 0,
    }),
    widget('Neo4jSource', 'Neo4j读取', '执行Cypher读取图数据', 'basic.neo4j', { spark: ['batch'] }, {
      datasourceId: undefined, cypher: 'MATCH (n) RETURN n', params: {}, limit: 1000,
    }),
    widget('OntologySource', '知识图谱读取', '按本体实体读取Neo4j数据', 'layout.knowledgeGraph', { spark: ['batch'] }, {
      datasourceId: undefined, ontologyId: undefined, entityLabel: '', filters: {}, orderField: '', orderDirection: 'ASC', limit: 1000,
    }),
    widget('KafkaSource', 'Kafka读取', 'Kafka流式或指定区间批量读取', 'basic.kafka', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined, topic: '', groupId: '', offset: 'latest', startingOffsets: '',
      commitMode: 'CHECKPOINT', autoCommitInterval: 5000, endingOffsets: 'latest',
    }),
    widget('MySQLCapture', 'MySQL CDC', 'MySQL Binlog变更捕获', 'basic.mysql', { flink: ['stream'] }, {
      datasourceId: undefined, databaseList: '', tableList: '.*', startup: 'latest', serverId: '',
      timeZone: 'Asia/Shanghai', includeSchema: false, includeSchemaChanges: false, scanNewlyAddedTable: false,
      poolSize: 20, fetchSize: 1024, splitSize: 0, connectTimeout: 30000,
      jdbcProperties: {}, debeziumProperties: {},
    }),
    widget('PostgreSQLCapture', 'PostgreSQL CDC', 'PostgreSQL逻辑复制变更捕获', 'basic.postgresql', { flink: ['stream'] }, {
      datasourceId: undefined, database: '', schemaList: 'public', tableList: '.*', startup: 'latest',
      slotName: '', decodingPluginName: 'pgoutput', includeSchema: true, debeziumProperties: {},
    }),
    widget('MongoCapture', 'MongoDB CDC', 'MongoDB Change Stream变更捕获', 'basic.mongodb', { flink: ['stream'] }, {
      datasourceId: undefined, databaseList: '', collectionList: '.*',
      startup: 'latest', copyExisting: true, scanFullChangelog: false, includeSchema: false,
      batchSize: 0, pollAwaitTimeMillis: 1000, pollMaxBatchSize: 0, heartbeatIntervalMillis: 0,
    }),
  ],
}, {
  name: '数据加工',
  children: [
    widget('SQLTransform', 'SQL', 'SQL转换', 'flow.transform', { spark: ['batch'], flink: ['batch'] }, { sql: '' }),
    widget('FilterTransform', '条件过滤', '按字段条件过滤数据，支持Flink JSON与CDC数据', 'flow.transform', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      field: '', operator: 'EQ', value: '', valueType: 'string', caseSensitive: true,
    }),
    widget('UnionTransform', '数据合并', '按入边顺序合并多个上游数据；要求结构一致', 'flow.transform', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }),
    widget('ConvertTransform', '字段映射', '映射目标字段并按需转换类型', 'flow.transform', { spark: ['batch'], flink: ['batch', 'stream'] }, {
      mode: 'KEEP_SOURCE', items: [],
    }),
    widget('WindowTransform', '窗口收集', '按条数或窗口超时触发，输出窗口批次信封', 'flow.transform', { flink: ['stream'] }, {
      keyField: '', windowSeconds: 60, maxCount: 100,
    }),
    widget('WindowUnwrapTransform', '窗口展开', '按 items 数组将窗口批次展开为逐条业务记录', 'flow.transform', { flink: ['stream'] }, {
      includeMetadata: false, metadataPrefix: '__window_',
    }),
    widget('AggregateTransform', '分组聚合', '按字段分组并计算聚合表达式', 'flow.transform', { spark: ['batch'], flink: ['batch'] }, {
      groupBy: '', aggregations: 'count(*) AS total',
    }),
    widget('SortTransform', '排序', '按指定字段排序', 'flow.transform', { spark: ['batch'], flink: ['batch'] }, {
      field: '', direction: 'ASC',
    }),
    widget('LimitTransform', '行数限制', '限制输出数据的行数', 'flow.transform', { spark: ['batch'], flink: ['batch'] }, {
      limit: 100,
    }),
    widget('JSONStringifyTransform', 'JSON序列化', '生成JSON字符串', 'flow.transform', { spark: ['batch'] }, {
      fields: [],
    }),
    {
      type: 'Jar',
      label: 'JAR作业',
      title: '上传或选择 JAR，也可在测试时直接使用本机 classpath 中的作业类',
      icon: 'flow.script',
      shape: 'flow-node',
      direction: 'transform',
      support: { spark: ['batch', 'stream'], flink: ['batch', 'stream'] },
      property: jarProperty,
      options: payload({ localMode: false, jarId: '', jarURI: '', pkgClass: '' }),
    },
  ],
}, {
  name: '数据写入',
  children: [
    widget('ConsoleSink', '控制台输出', '控制台输出', 'flow.sink', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      echoConfig: false,
    }),
    widget('HttpSink', 'HTTP写入', '将上游数据提交到远端HTTP接口', 'flow.sink', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      url: '', method: 'POST', params: {}, headers: {},
      body: { type: 'json', content: '', form: {} },
      timeout: 30, sslVerify: true, payloadMode: 'record', payloadField: '',
      batchSize: 1, flushInterval: 5000, retryCount: 0, checkField: '', checkValue: '', dataField: '',
    }),
    widget('JDBCSink', '数据库写入', '关系型数据库写入，支持主键 upsert', 'basic.database', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined, table: '', mode: 'append', keyFields: '', updateExclude: '', batchSize: 500, flushInterval: 5000,
    }),
    widget('MongoSink', 'MongoDB写入', 'MongoDB写入', 'basic.mongodb', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined, database: '', collection: '',
      operationType: 'update', idFieldList: '', batchSize: 1000, flushInterval: 5000,
    }),
    widget('Neo4jSink', 'Neo4j写入', '通过Cypher UNWIND批量写入图数据', 'basic.neo4j', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined, cypher: 'UNWIND $rows AS row\nCREATE (n:Record)\nSET n += row', batchSize: 500, flushInterval: 5000,
      requiredFields: [], allowedFields: [],
    }),
    widget('OntologySink', '知识图谱写入', '按本体实体写入Neo4j图数据', 'layout.knowledgeGraph', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined, ontologyId: undefined, entityLabel: '', batchSize: 500, flushInterval: 5000,
    }),
    widget('ElasticsearchSink', 'Elasticsearch写入', 'Elasticsearch写入', 'basic.elasticsearch', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined, collection: '', idField: '', mode: 'index', batchSize: 1000, flushInterval: 0,
    }),
    widget('KafkaSink', 'Kafka写入', 'Kafka流式或批量消息写入', 'basic.kafka', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined, topic: '', checkpoint: '', topicKey: '', partitionKey: '',
      messageField: 'message', semantic: 'AT_LEAST_ONCE',
    }),
  ],
}, {
  name: '配置参数',
  children: [
    widget('DatasourceConfig', '数据源配置', '为 JAR 节点提供数据源连接和连接池参数', 'basic.database', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      datasourceId: undefined,
      maximumPoolSize: 4,
      minimumIdle: 1,
      connectionTimeoutMs: 5000,
      validationTimeoutMs: 2000,
      idleTimeoutMs: 120000,
      maxLifetimeMs: 240000,
      keepaliveTimeMs: 60000,
      leakDetectionThresholdMs: 0,
    }),
    widget('APIConfig', '远端接口', '远端接口参数', 'flow.config', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      url: '', method: 'GET', params: {}, headers: {},
      body: { type: 'none', content: '', form: {} },
      timeout: 30, sslVerify: true,
      checkField: 'code', checkValue: '0', dataField: 'data',
    }),
    widget('DateGenerateConfig', '日期参数', '生成日期参数', 'basic.schedule', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      arg: '', datetime: '', pattern: 'yyyy-MM-dd HH:mm:ss', timezone: 'GMT+8', locale: 'zh_CN',
    }),
    widget('JSONConfig', 'JSON参数', 'JSON配置项', 'flow.config', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      json: '{}',
    }),
    widget('MergeConfig', '合并参数', '合并上游配置', 'flow.config', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      mergeType: 'map', arg: '', echoPrefix: '',
    }),
    widget('NumberGenerateConfig', '数值参数', '生成数值序列', 'flow.config', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      start: 0, step: 1, end: 0, divisor: 0, inner: '', outer: '',
    }),
    widget('CalendarOffsetConfig', '日历偏移', '日历字段偏移', 'flow.config', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      arg: '', reference: '', method: 'add', field: 0, value: 0, offset: 0, timezone: 'GMT+8', locale: 'zh_CN',
    }),
    widget('DateFormatConfig', '日期格式化', '时间戳格式化', 'flow.config', { spark: ['batch', 'stream'], flink: ['batch', 'stream'] }, {
      arg: '', reference: '', pattern: 'yyyy-MM-dd HH:mm:ss', timezone: 'GMT+8', locale: 'zh_CN',
    }),
  ],
}]

export default {
  canvas: { options: () => ({}), property: () => import('./Canvas.vue') },
  edge: { options: () => ({}), property: () => import('./EdgeProperty.vue') },
  widgets: DesignUtil.widgets(widgets),
  nodeGuides,
  httpMethods,
  httpBodyTypes,
  timezones: ['GMT', 'GMT+1', 'GMT+2', 'GMT+3', 'GMT+4', 'GMT+5', 'GMT+6', 'GMT+7', 'GMT+8', 'GMT+9', 'GMT+10', 'GMT+11', 'GMT-1', 'GMT-2', 'GMT-3', 'GMT-4', 'GMT-5', 'GMT-6', 'GMT-7', 'GMT-8', 'GMT-9', 'GMT-10', 'GMT-11'],
  locales: ['zh_CN', 'zh_TW', 'en_US', 'en_GB', 'ja_JP', 'ko_KR'],
  toolbars: [{
    type: 'hand', label: '拖动', icon: 'action.hand', selectable: true, selected: true, callback (toolbar: any, instance: any) { instance.flow.panning() },
  }, {
    type: 'lasso', label: '框选', icon: 'action.lasso', selectable: true, callback (toolbar: any, instance: any) { instance.flow.selecting() },
  }, {
    type: 'fit', label: '适合', icon: 'action.fit', callback (toolbar: any, instance: any) { instance.flow.fitting() },
  }, {
    type: 'divider',
  }, {
    type: 'clean', label: '清空', icon: 'action.clean', callback (toolbar: any, instance: any) {
      instance.flow.fromJSON()
      instance.flow.options.onBlankClick()
    },
  }],
  fields,
}
