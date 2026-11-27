# 定时任务

## 设计说明

### 任务编排

- 调度流程的基础参数保存在Job.JobDataMap中，流程共享参数保存在Flow.data中。
- 手动触发流程时，Trigger.JobDataMap用于覆盖Flow.data默认参数。
- 一个Flow对应一个Job和一个Trigger，Flow.group=Job.group=Trigger.group，Flow.name=Job.name=Trigger.name。

### RPC作业

- 业务服务通过 `/rpc/sync` 自动注册RPC作业；一个作业可以关联多个Cron触发器，触发器名称格式为 `作业名称@序号`。
- 管理端通过 `/rpcJob/*` 查询和维护RPC作业，不会改变业务侧的同步协议。
- 作业名称与分组是Quartz唯一标识，创建后不支持直接改名；修改Cron表达式时，已暂停的触发器会保持暂停状态。
- 管理页面入口为 `服务管理 / 定时任务 / RPC作业`，支持作业参数、多个调度计划、暂停恢复、手动执行和调用日志联动。


## 参考链接
- [Azkaban](https://azkaban.readthedocs.io/en/latest/)
- [tables_mysql_innodb.sql](https://github.com/quartz-scheduler/quartz/blob/v2.3.2/quartz-core/src/main/resources/org/quartz/impl/jdbcjobstore/tables_mysql_innodb.sql)
