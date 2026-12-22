package com.iisquare.fs.web.flink.service;

import org.apache.flink.api.common.RuntimeExecutionMode;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.configuration.CoreOptions;
import org.apache.flink.configuration.RestOptions;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.stereotype.Service;

/**
 * Flink 本地执行环境。
 *
 * Flink 2.x 已移除 DataSet API，流批统一由 DataStream API 承载：
 * - stream：RuntimeExecutionMode.STREAMING
 * - batch：RuntimeExecutionMode.BATCH
 * 每个作业使用独立环境，避免异步任务之间共享转换图、配置或运行状态。
 */
@Service
public class FlinkService {

    private StreamExecutionEnvironment environment(RuntimeExecutionMode mode, Configuration jobConfig) {
        Configuration config = new Configuration(jobConfig);
        config.set(CoreOptions.DEFAULT_PARALLELISM, 1);
        // Flink 2.x：Configuration#setString(String,String) 已移除，统一使用 ConfigOption
        config.set(RestOptions.BIND_PORT, "7080-7180");
        // 每个作业独立一个WebUi，执行execute方法会占用一个端口
        StreamExecutionEnvironment environment = StreamExecutionEnvironment.createLocalEnvironmentWithWebUI(config);
        environment.setRuntimeMode(mode);
        return environment;
    }

    /**
     * 为本次提交创建独立执行环境。批处理使用 BATCH，其余使用 STREAMING。
     */
    public StreamExecutionEnvironment newEnvironment(String model) {
        return newEnvironment(model, new Configuration());
    }

    /**
     * 使用作业级配置创建独立执行环境，检查点目录等创建期参数必须在此传入。
     */
    public StreamExecutionEnvironment newEnvironment(String model, Configuration jobConfig) {
        RuntimeExecutionMode mode = "batch".equals(model)
                ? RuntimeExecutionMode.BATCH : RuntimeExecutionMode.STREAMING;
        return environment(mode, jobConfig);
    }

}
