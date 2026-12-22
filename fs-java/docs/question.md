# question and answer
常见问题及解决方案

- Flink提交作业

    CliFronted客户端不要与主Jar放在一起，不然会导致类查找异常。
    - Cli：支持-C(--classpath)参数提交依赖Jar，实现类为CliFronted。
    - Rest：通过API接口先提交固定作业Jar，再通过/jars/:jarid/run运行作业。Flink 2.2 的 JarRun
      请求支持 `flinkConfiguration`，本项目通过 `pipeline.classpaths` 附加当前编排引用的节点Jar；
      不修改固定作业Jar，也不会用附加依赖覆盖 `pipeline.jars`。

- java.sql.SQLException: Value '0000-00-00' can not be represented as java.sql.Date
  - Java在处理MySQL中类型为Date，值为'0000-00-00'的字段时，会抛出异常。此时，可在jdbc连接url后面添加zeroDateTimeBehavior=convertToNull

