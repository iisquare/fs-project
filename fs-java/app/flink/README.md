# flink

Flink计算框架，侧重流式处理。

## JDK17

### VM options

- Run/Debug Configurations > Add Run Options > Add VM options
```
--add-opens java.base/java.util=ALL-UNNAMED
--add-exports java.base/sun.reflect.annotation=ALL-UNNAMED
```

## 依赖与部署

- `gradle :app:flink:jar` 生成作业入口 JAR，只包含应用类和内嵌的 `base:core`、`base:dag`。
- `gradle :app:flink:jars` 将作业附加依赖同步到 `build/opt`，不会修改本地开发使用的 `runtimeClasspath`。
- `build/opt` 不包含 Flink 发行版已经提供的框架模块（如 `flink-dist`、Table Planner、shaded 依赖）；
  部署时只同步该目录中的连接器和第三方依赖，不要用整个 `runtimeClasspath` 覆盖集群 `lib`。
- REST 提交只上传一个作业 JAR。若依赖没有打进作业 JAR，必须先将 `build/opt` 部署到计算节点的
  `$FLINK_HOME/lib`，否则会出现第三方类或连接器类缺失。
- 升级 Flink 后应核对 `FLINK_HOME/lib`，并同步维护 `build.gradle` 中的集群已有模块列表。

## 最佳实践

### 结构信息

```
stream.returns(Types.LIST(Types.STRING));
```

### 数据交互

Flink 2.x 已移除 DataSet API，流批统一基于 DataStream API，通过执行环境上的
`RuntimeExecutionMode`（`STREAMING`/`BATCH`）切换：

- `model=stream` → `RuntimeExecutionMode.STREAMING`
- `model=batch` → `RuntimeExecutionMode.BATCH`，数据源必须声明为有界（BOUNDED）

批处理SQL算子借助Table API（`StreamTableEnvironment`）实现，运行时依赖
`flink-table-planner-loader` 与 `flink-table-runtime`。

- 流处理算子
```
DataStream
```
- 数据格式
```
JsonNode
```
- 合并返回值
```
FlinkUtil.union()
```

### 插件开发

- 在 `ext:flink` 本地调试时无需构建 JAR：清空 `jarURI` 并填写完整 `pkgClass`，节点会从当前进程 classpath 加载。
- 正式运行时应配置可被计算节点访问的 `jarURI`，由 `JarClassLoader` 加载插件。
- Flink 2.x 用户代码默认使用 child-first classloader；不要将框架主依赖重复打包进插件，
  否则可能因类型来自不同 Class 实例而导致校验失败。
- 本地调试可在 `/bi/diagram/model` 导出编排，再把文件地址传给
  `FlinkApplication.main("file:///path/to/diagram.json")`；需要限制 JDBC 数据源读取行数时，
  可使用 `FlinkApplication.debug(uri)`（默认 200 行）或 `FlinkApplication.debug(uri, 0)`
  （不限制）。该入口只读取 `fs-bi-diagram` v1 导出文件，不访问编排服务接口。
