package com.iisquare.fs.app.flink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkCheckpointUtil;
import com.iisquare.fs.app.flink.core.FlinkRunner;
import com.iisquare.fs.base.dag.DAGCore;
import com.iisquare.fs.base.dag.core.DAGNode;
import com.iisquare.fs.base.dag.util.DAGUtil;
import org.apache.flink.api.common.RuntimeExecutionMode;
import org.apache.flink.configuration.Configuration;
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

    /**
     * 首个参数为 /bi/diagram/model 导出的本地 file:// 编排文件地址。
     */
    public static void main(String... args) throws Exception {
        if (null == args || args.length == 0 || null == args[0] || args[0].isBlank()) {
            throw new IllegalArgumentException("作业参数不能为空，需要传入本地编排导出文件的 file:// 地址");
        }
        execute(args[0], null);
    }

    /**
     * 从本地 file:// 导出文件调试执行，默认限制 200 行；limit=0 表示不限制。
     */
    public static void debug(String uri) throws Exception {
        debug(uri, 200);
    }

    /**
     * 从本地 file:// 导出文件调试执行；limit=0 表示不限制，正数最大限制 1000 行。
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
        Configuration configuration = FlinkCheckpointUtil.configuration(diagram);
        StreamExecutionEnvironment environment =
                StreamExecutionEnvironment.getExecutionEnvironment(configuration);
        environment.setRuntimeMode("stream".equals(model)
                ? RuntimeExecutionMode.STREAMING : RuntimeExecutionMode.BATCH);
        FlinkCheckpointUtil.configure(environment, diagram);
        FlinkRunner runner = new FlinkRunner(environment, diagram, nodes);
        runner.execute();
        String jobName = diagram.at("/name").asText(FlinkApplication.class.getSimpleName());
        runner.environment().execute(jobName);
    }

}
