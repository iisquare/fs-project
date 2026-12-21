package com.iisquare.fs.app.flink.core;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.flink.configuration.CheckpointingOptions;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.configuration.ExternalizedCheckpointRetention;
import org.apache.flink.core.execution.CheckpointingMode;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * 将编排中的检查点配置应用到 Flink 执行环境。
 *
 * 本地计算服务与远程 FlinkApplication 共用同一套转换逻辑，避免节点配置显示已启用
 * 检查点、实际执行环境却未开启。
 */
public final class FlinkCheckpointUtil {

    private FlinkCheckpointUtil() {
    }

    /**
     * 必须在创建执行环境前传入，用于设置检查点存储目录和保留数量。
     */
    public static Configuration configuration(JsonNode diagram) {
        Configuration configuration = new Configuration();
        int maxRetained = Math.max(1, diagram.at("/checkpoint/maxRetained").asInt(1));
        configuration.set(CheckpointingOptions.MAX_RETAINED_CHECKPOINTS, maxRetained);
        String checkpointPath = diagram.at("/checkpoint/path").asText("");
        if (!checkpointPath.isBlank()) {
            configuration.set(CheckpointingOptions.CHECKPOINTS_DIRECTORY, storageUri(checkpointPath));
        }
        return configuration;
    }

    /**
     * 配置检查点周期、模式、超时及并发参数。非流模式不启用检查点。
     */
    public static void configure(StreamExecutionEnvironment environment, JsonNode diagram) {
        environment.configure(configuration(diagram));
        if (!"stream".equals(diagram.at("/model").asText(""))) return;
        String checkpointPath = diagram.at("/checkpoint/path").asText("");
        CheckpointConfig checkpoint = environment.getCheckpointConfig();
        if (!enabled(diagram)) {
            checkpoint.disableCheckpointing();
            return;
        }
        long configuredInterval = diagram.at("/checkpoint/interval").asLong(0L);
        long interval = configuredInterval > 0L
                ? Math.max(1000L, configuredInterval) : 60000L;
        environment.enableCheckpointing(interval);
        checkpoint.setCheckpointingConsistencyMode(checkpointMode(diagram));
        long timeout = diagram.at("/checkpoint/timeout").asLong(0L);
        checkpoint.setCheckpointTimeout(timeout < 1000L ? 600000L : timeout);
        int minPause = Math.max(0, diagram.at("/checkpoint/minPause").asInt(0));
        int maxConcurrent = Math.max(1, diagram.at("/checkpoint/maxConcurrent").asInt(1));
        if (minPause > 0) maxConcurrent = 1;
        checkpoint.setMinPauseBetweenCheckpoints(minPause);
        checkpoint.setMaxConcurrentCheckpoints(maxConcurrent);
        checkpoint.setTolerableCheckpointFailureNumber(
                Math.max(0, diagram.at("/checkpoint/tolerableFailures").asInt(0)));
        long backlogInterval = diagram.at("/checkpoint/intervalDuringBacklog").asLong(0L);
        if (backlogInterval > 0L) {
            checkpoint.setCheckpointIntervalDuringBacklog(
                    Math.max(interval, backlogInterval));
        }
        checkpoint.enableUnalignedCheckpoints(
                diagram.at("/checkpoint/unaligned").asBoolean(false));
        if (!checkpointPath.isBlank()) {
            checkpoint.setExternalizedCheckpointRetention(retention(diagram));
        }
    }

    /**
     * 新编排使用 enabled；旧编排未保存该字段时，以是否配置持久化路径为准。
     */
    public static boolean enabled(JsonNode diagram) {
        JsonNode enabled = diagram.at("/checkpoint/enabled");
        if (!enabled.isMissingNode()) return enabled.asBoolean(false);
        return !diagram.at("/checkpoint/path").asText("").isBlank();
    }

    private static String storageUri(String path) {
        String value = path == null ? "" : path.trim();
        if (value.matches("^[A-Za-z][A-Za-z0-9+.-]*://.*")) return value;
        return "file://" + value;
    }

    private static ExternalizedCheckpointRetention retention(JsonNode diagram) {
        String value = diagram.at("/checkpoint/retention")
                .asText("RETAIN_ON_CANCELLATION");
        try {
            return ExternalizedCheckpointRetention.valueOf(value);
        } catch (Exception ignored) {
            return ExternalizedCheckpointRetention.RETAIN_ON_CANCELLATION;
        }
    }

    private static CheckpointingMode checkpointMode(JsonNode diagram) {
        String value = diagram.at("/checkpoint/mode").asText("EXACTLY_ONCE");
        return "AT_LEAST_ONCE".equalsIgnoreCase(value)
                ? CheckpointingMode.AT_LEAST_ONCE : CheckpointingMode.EXACTLY_ONCE;
    }
}
