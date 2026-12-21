# 数据采集

## 架构设计

### 采集角色

- 服务端（Spider）：用于配置和分发作业，负责任务调度、状态存储、采集结果数据存储。
- 采集端（Crawler）：从服务端获取任务，执行完成后将结果提交回服务端，若响应类型为文件，则转存到文件存储。
- 浏览器端（Browser）：使用 Playwright 执行动态页面，将渲染后的 HTML 返回给采集端。
- 助手端（Assist）：辅助页面进行拦截验证。
- 识别端（AI）：图片识别、手势识别等。

### 协作角色

- 清洗端（ETL）：将采集的原始数据，按照一定的规则处理为高质量的业务数据，同时将正文中的图片转存到图床。
> 清洗算法：页面类型判定（首页、列表页、详情页等）、新渠道发现、列表首页标记、详情提取。

### 原则

- 全量采集：只要在白名单中的站点，尽可能高效全面的采集下来。
- 增量采集：根据清洗端标记的列表首页，定期进行回溯，根据列表项重复率确定是否进行翻页。
- 存储方式：服务端负责将采集结果存储到Mongo集合，采集端在请求链接时负责将文件转存到S3对象存储桶，清洗端负责将正文中的图片写入到图床。

### 智能采集

- 页面类型由静态 HTML DOM 判定，`type` 取值为 `list`（列表）、`detail`（详情）或 `other`（其他）。
- 每次采集会按目标 Mongo 集合比对当前页面链接。发现新链接后，将新链接和本次页面中已判定为 `list` 的旧链接以强制重采方式入队。
- `crawl_times` 累计页面采集次数，`new_link_times` 累计该页面发现新链接的次数，两项均使用 MongoDB `$inc` 原子更新。
- 模板配置的 `params.collectExternalLinks` 控制泛采集、智能采集是否自动跟随外链，未配置时为 `true`。设为 `false` 后，自动发现的链接必须与当前任务链接同主机名，同一链路从各自的种子链接逐跳保持该域名，同时仍需满足白名单和黑名单；手工提交的种子链接不受此限制。单页采集、定向采集不自动扩展链接，不适用此项。该配置随模板发布写入作业快照，不在执行作业时作单次覆盖。

### 实体

- 作业：为避免资源浪费，每个模板仅保留一个调度作业。通过发布操作将模板配置同步到作业，通过运行操作执行作业调度，多次执行操作共享同一个调度队列。
- 请求频率：全局共享，防止多个作业请求同一域名，导致请求数过多。可以通过设置每作业、每域名、每节点、每代理，控制请求数的共享范围。

### 配置

- 作业最大线程数：限制作业可申请的最大资源数量。
- 请求频率并行度：按共享范围，限制同时在执行的请求数量。
- 请求频率并发数：按共享范围，限制特定间隔内已发出请求的数量。
- 页面请求策略：泛采集、单页采集和智能采集按渠道站点配置 `http` 或 `browser`，
  以及页面就绪条件、等待元素和超时；定向采集按流程页面配置。模板不再保存请求模式。
  浏览器模式按 ZooKeeper `/runtime/browsers` 中上报的实时负载选择节点。
- 浏览器资源不足：采集端不等待和重试，立即把任务作为可重试错误上报，由 Spider
  将任务放回 Redis 队列。是否继续调度由 Token、优先级和模板停顿参数共同控制。

### 代理调度与状态保持

- 代理渠道（Proxy Channel）维护静态资源池或渠道提取 API，内置 `static`、`generic`、
  快代理、巨量IP、芝麻代理、IPIDEA、Bright Data 适配器。提取参数和响应字段映射均保存在
  渠道 JSON 配置中，不依赖固定 SDK。
- 代理分组（Proxy Group）通过 `channel_ids` 配置一个或多个渠道，将这些渠道返回的资源合并成一个资源池，
  统一使用分组配置的协议、区域、轮换策略、租约时长、粘性时长、最大活动租约、超时和失败
  阈值。已删除或禁用的渠道会在运行时自动剔除，某个渠道提取失败时会继续使用其他可用渠道。模板通过 `proxyGroupId` 选择分组，
  并配置 `rotate`（每任务轮换）或 `sticky`（粘性使用）。
- 状态保持支持“按模板保持”和“按任务保持”两种模式。状态（HTTP Cookie/认证请求头、
  Playwright storage state）与代理资源绑定在 Redis 租约中，任务上报时回写；资源失效
  后保留状态并在下次申请时重新绑定资源。
- `/node/obtain` 在分配任务时返回代理配置和初始状态，`/node/report` 完成状态回写、
  租约释放和统计。按代理计频通过资源 IP 生成限频键。
- 管理接口为 `/proxy/channel/*`、`/proxy/group/*`、`GET /proxy/stats`。分组外部接口为
  `POST /proxy/service/{code}/acquire`、`heartbeat`、`release` 和
  `GET /proxy/service/{code}/stats`，需在分组中配置访问密钥。
- 统计维度支持 `group`、`channel`、`protocol`、`resource`、`status`，指标包括申请量、
  成功率、失败量、活动租约、状态绑定数和平均耗时。统计存于 Redis，保留 7 天。

已有数据库先执行：

```bash
mysql -u root -p fs_project < docs/fs_project_spider_proxy.sql
```

已有旧版代理分组数据时，先执行一次
`docs/fs_project_spider_proxy_group_channels_upgrade.sql`，将分组原有的单渠道写入 `channel_ids`，
再删除旧的 `channel_id` 字段。

分组申请示例：

```bash
curl -X POST http://127.0.0.1:7806/proxy/service/account-pool/acquire \
  -H 'Content-Type: application/json' \
  -H 'X-Proxy-Access-Key: your-access-key' \
  -d '{"clientId":"crawler-1","stateKey":"account-42","sticky":true,"stateTtl":1800}'
```

返回中的 `proxy` 用于建立 HTTP/SOCKS5 代理，`headers` 包含代理认证，`state` 是该
资源当前绑定的会话状态。外部调用方完成请求后使用 `release`，或通过 `heartbeat`
续租；内部采集端由 `/node/report` 自动完成相同的状态回写和租约处理。

### 无头浏览器节点

```bash
gradle :web:browser:installPlaywright
gradle :web:browser:bootJar
```

浏览器服务的 ZooKeeper 命名空间必须与 Spider/Crawler 一致。服务默认监听 `7836` 端口，
通过 `web/browser` 的 `application.yml` 调整并发数、超时、资源拦截和启动参数。

### 研发计划

- 浏览器交互动作与网络请求捕获
