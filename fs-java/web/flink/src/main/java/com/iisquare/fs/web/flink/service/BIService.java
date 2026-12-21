package com.iisquare.fs.web.flink.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.FlinkApplication;
import com.iisquare.fs.app.flink.core.FlinkCheckpointUtil;
import com.iisquare.fs.app.flink.core.FlinkRunner;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.DAGCore;
import com.iisquare.fs.base.dag.core.DAGExecution;
import com.iisquare.fs.base.dag.core.DAGException;
import com.iisquare.fs.base.dag.core.DAGNode;
import com.iisquare.fs.base.dag.util.DAGUtil;
import com.iisquare.fs.web.flink.client.FlinkClusterClient;
import org.apache.flink.api.common.JobExecutionResult;
import org.apache.flink.core.execution.JobClient;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class BIService {

    private static final Logger log = LoggerFactory.getLogger(BIService.class);

    @Autowired
    FlinkService flinkService;
    @Value("${flink.jobJar:}")
    private String jobJar;
    private static Map<String, JobClient> clients = new ConcurrentHashMap<>();
    static Map<String, Class<? extends DAGNode<?>>> node;
    static Map<String, Class<? extends DAGNode<?>>> batch;
    static Map<String, Class<? extends DAGNode<?>>> stream;

    static {
        try {
            node = DAGUtil.scanNodes(
                    FlinkApplication.class.getPackage().getName() + ".node",
                    DAGCore.class.getPackage().getName() + ".node",
                    DAGCore.class.getPackage().getName() + ".config");
            batch = DAGUtil.scanNodes(
                    FlinkApplication.class.getPackage().getName() + ".batch");
            stream = DAGUtil.scanNodes(
                    FlinkApplication.class.getPackage().getName() + ".stream");
        } catch (ClassNotFoundException e) {
            throw new RuntimeException(e);
        }
    }

    public Map<String, Object> clients() {
        ObjectNode result = DPUtil.objectNode();
        for (Map.Entry<String, JobClient> entry : clients.entrySet()) {
            result.replace(entry.getKey(), FlinkUtil.client(entry.getValue()));
        }
        return ApiUtil.result(0, null, result);
    }

    public Map<String, Object> dag(JsonNode diagram) {
        JsonNode cluster = diagram.at("/cluster");
        String debugId = diagram.at("/debug").asText("");
        if ("remote".equals(cluster.at("/mode").asText(""))) {
            if (!DPUtil.empty(debugId)) {
                return ApiUtil.result(1504, "节点调试需在本地引擎执行，远程集群作业不支持逐节点调试", debugId);
            }
            if (DPUtil.empty(jobJar)) {
                return ApiUtil.result(2005, "作业Jar未配置", "flink.jobJar");
            }
            String jobName = diagram.at("/remoteName").asText(
                    diagram.at("/name").asText("fs-flink-job"));
            String diagramUrl = diagram.at("/diagramUrl").asText("");
            String arg = FlinkClusterClient.diagramArg(diagramUrl, diagram);
            ObjectNode remote = remoteCluster(cluster);
            String savepointPath = diagram.at("/recovery/savepointPath").asText("");
            boolean allowNonRestoredState = diagram.at("/recovery/allowNonRestoredState")
                    .asBoolean(false);
            return FlinkClusterClient.submit(remote, jobName, arg,
                    cluster.at("/resourceAmount").asInt(0), savepointPath, allowNonRestoredState);
        }
        String model = diagram.at("/model").asText("");
        if (!"batch".equals(model) && !"stream".equals(model)) {
            return ApiUtil.result(1503, "处理模式仅支持batch与stream", model);
        }
        Map<String, Class<? extends DAGNode<?>>> nodes = new LinkedHashMap<>();
        nodes.putAll(node);
        nodes.putAll(batch);
        nodes.putAll(stream);
        // 批处理与流处理共用 DataStream API，执行环境按处理模式选择
        // 流作业的检查点、存储目录和取消策略属于单个作业，不能污染复用的执行环境。
        StreamExecutionEnvironment environment = "stream".equals(model) || !DPUtil.empty(debugId)
                ? flinkService.newEnvironment(model) : flinkService.environment(model);
        FlinkCheckpointUtil.configure(environment, diagram);
        FlinkRunner runner = new FlinkRunner(
                environment, diagram, nodes);
        try {
            if (!DPUtil.empty(debugId)) {
                long started = System.currentTimeMillis();
                log.info("[flink-debug] start diagram={} node={} model={} limit={}",
                        diagram.at("/id").asInt(), debugId, model, diagram.at("/debugLimit").asInt());
                runner.debug(debugId);
                DAGExecution execution = runner.execute();
                ObjectNode data = debugData(debugId, execution, true, null);
                log.info("[flink-debug] finish node={} succeeded={} nodes={} elapsed={}ms",
                        debugId, true, execution.items().size(), System.currentTimeMillis() - started);
                return ApiUtil.result(0, null, data);
            }
            runner.execute();
            String jobName = diagram.at("/name").asText(this.getClass().getSimpleName());
            if ("batch".equals(model)) {
                // 批处理同步执行，执行结束即完成
                JobExecutionResult execute = runner.stream().execute(jobName);
                return ApiUtil.result(0, null, execute.getJobID().toString());
            }
            JobClient client = runner.stream().executeAsync(jobName);
            String jobId = client.getJobID().toString();
            clients.put(jobId, client);
            return ApiUtil.result(0, null, FlinkUtil.client(client));
        } catch (Exception e) {
            if (!DPUtil.empty(debugId)) {
                DAGExecution execution = e instanceof DAGException dagException
                        ? dagException.execution() : null;
                String message = e instanceof DAGException dagException
                        ? dagException.detail() : e.getMessage();
                if (DPUtil.empty(message)) message = e.getClass().getName();
                log.warn("[flink-debug] failed node={} nodes={} message={}",
                        debugId, null == execution ? 0 : execution.items().size(), message, e);
                return ApiUtil.result(0, null, debugData(debugId, execution, false, message));
            }
            log.error("[flink-dag] submit failed", e);
            return ApiUtil.result(500, null, ApiUtil.getStackTrace(e));
        }
    }

    /**
     * 节点调试结果既包含逐节点执行明细，也包含各节点的数据预览。
     */
    private ObjectNode debugData(
            String debugId, DAGExecution execution, boolean succeeded, String message) {
        DAGExecution report = null == execution ? new DAGExecution() : execution;
        ObjectNode data = DPUtil.objectNode();
        data.put("debug", debugId);
        data.put("succeeded", succeeded);
        if (!DPUtil.empty(message)) data.put("message", message);
        data.set("outputs", report.outputs());
        ArrayNode details = data.putArray("execution");
        for (DAGExecution.NodeExecution item : report.items().values()) {
            ObjectNode row = details.addObject();
            row.put("id", item.getId());
            row.put("name", item.getName());
            row.put("type", item.getType());
            row.put("outputType", item.getOutputType());
            row.put("elapsedMs", item.getElapsedMs());
            row.put("succeed", item.succeed());
            row.put("error", item.getError());
            row.set("preview", null == item.getPreview() ? DPUtil.toJSON(null) : item.getPreview());
        }
        JsonNode finalValue = report.outputs().get(debugId);
        data.set("final", null == finalValue ? DPUtil.toJSON(null) : finalValue);
        return data;
    }

    public Map<String, Object> clusterTest(JsonNode content) {
        return FlinkClusterClient.test(content);
    }

    /**
     * 作业入口和 Jar 属于计算服务部署配置；服务级 Jar 配置优先于集群历史配置。
     */
    private ObjectNode remoteCluster(JsonNode cluster) {
        ObjectNode result = cluster.isObject() ? ((ObjectNode) cluster).deepCopy() : DPUtil.objectNode();
        result.put("jar", jobJar);
        result.put("entryClass", FlinkClusterClient.ENTRY_CLASS);
        return result;
    }

    public Map<String, Object> jobStatus(JsonNode content, String jobId) {
        if (!"remote".equals(content.at("/mode").asText("")) && clients.containsKey(jobId)) {
            JobClient client = clients.get(jobId);
            ObjectNode node = FlinkUtil.client(client);
            if (client.getJobExecutionResult().isDone()) {
                node.put("state", client.getJobExecutionResult().isCancelled() ? "CANCELED" : "FINISHED");
                if (client.getJobExecutionResult().isCompletedExceptionally()) {
                    node.put("state", "FAILED");
                    try {
                        client.getJobExecutionResult().get();
                        node.put("exception", "作业执行异常");
                    } catch (Exception e) {
                        Throwable cause = e.getCause();
                        node.put("exception", null == cause ? e.getMessage() : cause.getMessage());
                    }
                }
            } else {
                node.put("state", "RUNNING");
            }
            return ApiUtil.result(0, null, node);
        }
        return FlinkClusterClient.status(content, jobId);
    }

    public Map<String, Object> jobCancel(JsonNode content, String jobId) {
        if (!"remote".equals(content.at("/mode").asText("")) && clients.containsKey(jobId)) {
            clients.get(jobId).cancel();
            return ApiUtil.result(0, null, true);
        }
        return FlinkClusterClient.cancel(content, jobId);
    }

    public Map<String, Object> jobLog(
            JsonNode content, String jobId, String logType, Integer byteLength) {
        if (!"remote".equals(content.at("/mode").asText("")) && clients.containsKey(jobId)) {
            return ApiUtil.result(2018,
                    "本地 Flink 作业暂不支持在线读取日志，请查看 fs-flink-service 运行日志", jobId);
        }
        return FlinkClusterClient.jobLog(content, jobId, logType, byteLength);
    }

}
