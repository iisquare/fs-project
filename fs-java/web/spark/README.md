# Spark Web

## Web UI

默认地址：`http://127.0.0.1:4040`。`web:spark` 启动时会创建 SparkContext，因此
服务启动后即可访问；服务停止后关闭。远程访问时替换为运行服务的主机地址并放行防火墙。

`4040` 被占用时，Spark 会尝试 `4041`、`4042` 等端口，实际地址以
`SparkContext.uiWebUrl()` 为准。`4040` 不是 `web:spark` 后端端口（开发配置为
`7822`），也不同于 Standalone Master/Worker WebUI 的 `18080`/`18081`。

## 配置

通过 Spark 配置项 `spark.ui.port` 指定优先端口，直接启动时加入 JVM 参数：

```sh
java -Dspark.ui.port=4040 -jar web/spark/build/libs/fs-project-web-spark-0.0.1-SNAPSHOT.jar
```

服务或容器部署时，将 `-Dspark.ui.port=4040` 加入 JVM 参数。远程作业通过
`spark-submit --conf spark.ui.port=4040`，或在计算集群配置的 `conf` 中设置：

```json
{
  "spark.ui.port": "4040"
}
```

不要使用 `server.port` 配置 Spark UI 端口。

## 参考
