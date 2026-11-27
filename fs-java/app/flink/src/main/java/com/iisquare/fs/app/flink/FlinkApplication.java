package com.iisquare.fs.app.flink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkRunner;
import com.iisquare.fs.base.dag.DAGCore;
import com.iisquare.fs.base.dag.core.DAGNode;
import com.iisquare.fs.base.dag.util.DAGUtil;
import org.apache.flink.api.common.RuntimeExecutionMode;
import org.apache.flink.configuration.CheckpointingOptions;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.configuration.ExternalizedCheckpointRetention;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Flink 作业入口。
 *
 * Flink 2.x 已移除 DataSet API，流批统一基于 DataStream API，通过 RuntimeExecutionMode 切换：
 * batch-BATCH，stream-STREAMING。
 */
public class FlinkApplication {

    public static void main(String... args) throws Exception {
        if (null == args || args.length == 0 || null == args[0] || args[0].isBlank()) {
            throw new IllegalArgumentException("作业参数不能为空，需要传入编排快照地址或Base64内容");
        }
        execute(args[0], null);
    }

    /**
     * 本地调试执行，默认限制 200 行；limit=0 表示不限制。
     */
    public static void debug(String uri) throws Exception {
        debug(uri, 200);
    }

    /**
     * 本地调试执行；limit=0 表示不限制，正数最大限制 1000 行。
     */
    public static void debug(String uri, int limit) throws Exception {
        execute(uri, Math.max(0, limit));
    }

    private static void execute(String uri, Integer debugLimit) throws Exception {
        JsonNode diagram = DAGUtil.loadDiagram(uri);
        if (null != debugLimit && diagram instanceof ObjectNode root) {
            root.put("debugLimit", debugLimit);
        }
        String model = diagram.at("/model").asText("");
        if (!"batch".equals(model) && !"stream".equals(model)) {
            throw new RuntimeException("处理模式仅支持batch与stream，当前model=" + model);
        }
        Map<String, Class<? extends DAGNode<?>>> nodes = new LinkedHashMap<>();
        nodes.putAll(DAGUtil.scanNodes(
                FlinkApplication.class.getPackage().getName() + ".node",
                DAGCore.class.getPackage().getName() + ".node",
                DAGCore.class.getPackage().getName() + ".config"));
        // 批处理与流处理节点一并纳入，具体语义由执行模式决定
        nodes.putAll(DAGUtil.scanNodes(FlinkApplication.class.getPackage().getName() + ".batch"));
        nodes.putAll(DAGUtil.scanNodes(FlinkApplication.class.getPackage().getName() + ".stream"));
        Configuration configuration = new Configuration();
        String checkpointPath = diagram.at("/checkpoint/path").asText("");
        long configuredInterval = diagram.at("/checkpoint/interval").asLong(0L);
        long checkpointInterval = configuredInterval > 0L
                ? Math.max(1000L, configuredInterval) : 60000L;
        boolean explicitCheckpointing = diagram.has("/checkpoint/enabled")
                ? diagram.at("/checkpoint/enabled").asBoolean(false)
                : !checkpointPath.isBlank();
        boolean checkpointing = "stream".equals(model)
                && explicitCheckpointing;
        int maxRetained = Math.max(1, diagram.at("/checkpoint/maxRetained").asInt(0));
        if (maxRetained < 1) maxRetained = 1;
        configuration.set(CheckpointingOptions.MAX_RETAINED_CHECKPOINTS, maxRetained);
        if (!checkpointPath.isBlank()) {
            configuration.set(CheckpointingOptions.CHECKPOINTS_DIRECTORY, storageUri(checkpointPath));
        }
        StreamExecutionEnvironment environment =
                StreamExecutionEnvironment.getExecutionEnvironment(configuration);
        environment.setRuntimeMode("stream".equals(model)
                ? RuntimeExecutionMode.STREAMING : RuntimeExecutionMode.BATCH);
        if (checkpointing) {
            environment.enableCheckpointing(checkpointInterval);
            CheckpointConfig checkpoint = environment.getCheckpointConfig();
            checkpoint.setCheckpointingMode(checkpointMode(diagram));
            long checkpointTimeout = diagram.at("/checkpoint/timeout").asLong(0L);
            if (checkpointTimeout < 1000L) checkpointTimeout = 600000L;
            checkpoint.setCheckpointTimeout(checkpointTimeout);
            int minPause = Math.max(0, diagram.at("/checkpoint/minPause").asInt(0));
            int maxConcurrent = Math.max(1,
                    diagram.at("/checkpoint/maxConcurrent").asInt(1));
            if (minPause > 0) maxConcurrent = 1;
            checkpoint.setMinPauseBetweenCheckpoints(minPause);
            checkpoint.setMaxConcurrentCheckpoints(maxConcurrent);
            checkpoint.setTolerableCheckpointFailureNumber(
                    Math.max(0, diagram.at("/checkpoint/tolerableFailures").asInt(0)));
            long backlogInterval = diagram.at("/checkpoint/intervalDuringBacklog").asLong(0L);
            if (backlogInterval > 0L) {
                checkpoint.setCheckpointIntervalDuringBacklog(
                        Math.max(checkpointInterval, backlogInterval));
            }
            checkpoint.enableUnalignedCheckpoints(
                    diagram.at("/checkpoint/unaligned").asBoolean(false));
            if (!checkpointPath.isBlank()) {
                checkpoint.setExternalizedCheckpointRetention(retention(diagram));
            }
        }
        FlinkRunner runner = new FlinkRunner(environment, diagram, nodes);
        runner.execute();
        String jobName = diagram.at("/name").asText(FlinkApplication.class.getSimpleName());
        runner.stream().execute(jobName);
    }

    private static String storageUri(String path) {
        String value = path == null ? "" : path.trim();
        if (value.matches("^[A-Za-z][A-Za-z0-9+.-]*://.*")) return value;
        return "file://" + value;
    }

    private static ExternalizedCheckpointRetention retention(JsonNode diagram) {
        String value = diagram.at("/checkpoint/retention").asText("RETAIN_ON_CANCELLATION");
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
