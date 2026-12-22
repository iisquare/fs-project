# Flink Web

## Web UI

独立 Flink 集群默认地址：`http://127.0.0.1:8081`。WebUI 与 REST API 共用该端口，
`6123` 是 JobManager RPC 端口。远程访问时替换为 JobManager 主机地址并放行防火墙。

端口可访问时机：

- 启动 `web:flink` 只会监听后端服务端口 `7823`，不会启动独立 Flink 集群，此时
  `8081` 不可访问。
- 独立集群的 JobManager 启动后，`8081` 即可访问。
- 本地内嵌模式在提交作业时才创建 MiniCluster，并从 `7080-7180` 分配一个端口；
  WebUI 随作业结束而关闭。

## 配置

独立集群在 `../../app/flink/conf/flink-conf.yaml` 中配置：

```yaml
rest.address: 127.0.0.1
rest.port: 8081
```

需要监听所有网卡时增加 `rest.bind-address: 0.0.0.0`，修改后重启 Flink 集群。
BI 计算集群中，REST 地址填 `http://host:8081`，Flink WebUI 地址可填相同地址或留空；
命令行提交的 JobManager 地址填 `host:8081`。

本地内嵌模式的端口范围由 `FlinkService` 的 `RestOptions.BIND_PORT` 控制，不受
`server.port` 或 `flink-conf.yaml` 影响；修改后需重启 `web:flink`。

## 参考
