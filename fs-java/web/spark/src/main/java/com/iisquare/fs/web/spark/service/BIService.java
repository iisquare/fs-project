package com.iisquare.fs.web.spark.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.spark.SparkApplication;
import com.iisquare.fs.app.spark.core.SparkRunner;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.DAGCore;
import com.iisquare.fs.base.dag.core.DAGExecution;
import com.iisquare.fs.base.dag.core.DAGException;
import com.iisquare.fs.base.dag.core.DAGNode;
import com.iisquare.fs.base.dag.util.DAGUtil;
import com.iisquare.fs.web.spark.client.SparkClusterClient;
import com.iisquare.fs.web.spark.unit.DatasetUnit;
import com.iisquare.fs.web.spark.unit.MatrixUnit;
import com.iisquare.fs.web.spark.unit.TestUnit;
import com.iisquare.fs.web.spark.unit.VisualizeUnit;
import jakarta.annotation.PreDestroy;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.streaming.StreamingQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

@Service
public class BIService {

    private static final String STATE_RUNNING = "RUNNING";
    private static final String STATE_FINISHED = "FINISHED";
    private static final String STATE_FAILED = "FAILED";
    private static final String STATE_CANCELLED = "CANCELLED";
    private static final long LOCAL_JOB_RETENTION_MS = 6 * 60 * 60 * 1000L;

    @Autowired
    SparkService sparkService;
    @Value("${spark.jobJar:}")
    private String jobJar;
    // 本地流式查询注册表：作业标识 -> 流查询，用于状态查询与取消
    private static Map<String, StreamingQuery> queries = new ConcurrentHashMap<>();
    // 本地批处理注册表：提交接口立即返回，后台执行，作业监控通过 jobStatus 回收终态。
    private final Map<String, LocalBatchJob> batchJobs = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock runtimeLock = new ReentrantReadWriteLock(true);
    private final ExecutorService batchExecutor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "fs-spark-local-batch");
        thread.setDaemon(true);
        return thread;
    });
    static Map<String, Class<? extends DAGNode<?>>> node;
    static Map<String, Class<? extends DAGNode<?>>> batch;
    static Map<String, Class<? extends DAGNode<?>>> stream;

    static {
        try {
            node = DAGUtil.scanNodes(
                    SparkApplication.class.getPackage().getName() + ".node",
                    DAGCore.class.getPackage().getName() + ".node",
                    DAGCore.class.getPackage().getName() + ".config");
            batch = DAGUtil.scanNodes(
                    SparkApplication.class.getPackage().getName() + ".batch");
            stream = DAGUtil.scanNodes(
                    SparkApplication.class.getPackage().getName() + ".stream");
        } catch (ClassNotFoundException e) {
            throw new RuntimeException(e);
        }
    }

    public Map<String, Object> dag(JsonNode diagram) {
        JsonNode cluster = diagram.at("/cluster");
        String debugId = diagram.at("/debug").asText("");
        if ("remote".equals(cluster.at("/mode").asText(""))) {
            if (!DPUtil.empty(debugId)) {
                return ApiUtil.result(1504, "节点调试需在本地引擎执行，远程集群作业不支持逐节点调试", debugId);
            }
            if (DPUtil.empty(jobJar)) {
                return ApiUtil.result(2005, "作业Jar未配置", "spark.jobJar");
            }
            String jobName = diagram.at("/remoteName").asText(
                    diagram.at("/name").asText("fs-spark-job"));
            String diagramUrl = diagram.at("/diagramUrl").asText("");
            String arg = SparkClusterClient.diagramArg(diagramUrl, diagram);
            ObjectNode remote = remoteCluster(cluster);
            return SparkClusterClient.submit(remote, jobName, arg, cluster.at("/resourceAmount").asInt(0));
        }
        String model = diagram.at("/model").asText();
        if (!"batch".equals(model) && !"stream".equals(model)) {
            return ApiUtil.result(1503, "处理模式仅支持batch与stream", model);
        }
        runtimeLock.readLock().lock();
        try {
            Map<String, Class<? extends DAGNode<?>>> nodes = new LinkedHashMap<>();
            nodes.putAll(node);
            // Kafka 等流包节点同时实现了批处理分支，节点自身会按 SparkRunner 的模型切换行为。
            // 本地执行需要完整注册，不能按包名过滤，否则 spark/batch 会找不到 KafkaSource/KafkaSink。
            nodes.putAll(batch);
            nodes.putAll(stream);
            SparkService.Lease lease = sparkService.acquire();
            SparkSession session = lease.session();
            SparkRunner runner = new SparkRunner(session, diagram, nodes);
            try {
                if (!DPUtil.empty(debugId)) {
                    runner.debug(debugId);
                    DAGExecution execution = runner.execute();
                    return ApiUtil.result(0, null, debugData(debugId, execution, true, null));
                }
                if ("stream".equals(model)) {
                    runner.execute();
                    // 流式作业异步运行，返回已启动的流查询标识供状态监控使用
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (StreamingQuery query : session.streams().active()) {
                        queries.put(query.id().toString(), query);
                        list.add(query(query));
                    }
                    ObjectNode data = DPUtil.objectNode();
                    data.put("model", model).put("name", diagram.at("/name").asText(""));
                    data.replace("queries", DPUtil.toJSON(list));
                    return ApiUtil.result(0, null, data);
                }
                return submitLocalBatch((ObjectNode) diagram, nodes, model);
            } catch (Exception e) {
                if (!DPUtil.empty(debugId)) {
                    DAGExecution execution = e instanceof DAGException dagException
                            ? dagException.execution() : null;
                    if (null != execution) {
                        return ApiUtil.result(0, null,
                                debugData(debugId, execution, false, e.getMessage()));
                    }
                }
                return ApiUtil.result(500, null, ApiUtil.getStackTrace(e));
            } finally {
                lease.close();
            }
        } finally {
            runtimeLock.readLock().unlock();
        }
    }

    /**
     * 本地批处理异步执行。请求线程只负责登记任务和返回标识，避免长作业占用 HTTP 请求。
     */
    private Map<String, Object> submitLocalBatch(
            ObjectNode diagram, Map<String, Class<? extends DAGNode<?>>> nodes, String model) {
        evictFinishedJobs();
        String jobId = UUID.randomUUID().toString().replace("-", "");
        String name = diagram.at("/name").asText("local-spark-batch");
        LocalBatchJob job = new LocalBatchJob(jobId, name);
        SparkService.Lease lease = null;
        try {
            lease = sparkService.acquire();
            SparkSession session = lease.session();
            job.webUrl = sparkWebUrl(session);
            batchJobs.put(jobId, job);
            ObjectNode executionDiagram = diagram.deepCopy();
            Future<?> future = batchExecutor.submit(
                    () -> executeLocalBatch(job, executionDiagram, nodes));
            job.setFuture(future);
            ObjectNode data = job.status();
            data.put("model", model);
            data.put("name", name);
            data.put("asynchronous", true);
            return ApiUtil.result(0, null, data);
        } catch (Exception e) {
            batchJobs.remove(jobId);
            return ApiUtil.result(500, "提交本地 Spark 作业失败", exceptionMessage(e));
        } finally {
            if (null != lease) lease.close();
        }
    }

    private void executeLocalBatch(
            LocalBatchJob job, ObjectNode diagram,
            Map<String, Class<? extends DAGNode<?>>> nodes) {
        try (SparkService.Lease lease = sparkService.acquire()) {
            SparkSession session = lease.session();
            session.sparkContext().setJobGroup(job.id, job.name, true);
            try {
                new SparkRunner(session, diagram, nodes).execute();
                job.finish(STATE_FINISHED, "");
            } finally {
                session.sparkContext().clearJobGroup();
            }
        } catch (Throwable e) {
            String message = exceptionMessage(e);
            job.finish(job.isCancelled() ? STATE_CANCELLED : STATE_FAILED, message);
        }
    }

    private String sparkWebUrl(SparkSession session) {
        scala.Option<String> url = session.sparkContext().uiWebUrl();
        return url.isDefined() ? url.get() : "";
    }

    private String exceptionMessage(Throwable error) {
        if (error instanceof DAGException dagException && !DPUtil.empty(dagException.detail())) {
            return dagException.detail();
        }
        String message = DPUtil.trim(error.getMessage());
        return DPUtil.empty(message) ? error.getClass().getSimpleName() : message;
    }

    private void evictFinishedJobs() {
        long now = System.currentTimeMillis();
        batchJobs.entrySet().removeIf(entry -> entry.getValue().canEvict(now));
    }

    /**
     * 节点调试结果既包含逐节点执行明细，也包含各节点的数据预览。
     */
    private ObjectNode debugData(
            String debugId, DAGExecution execution, boolean succeeded, String message) {
        ObjectNode data = DPUtil.objectNode();
        data.put("debug", debugId);
        data.put("succeeded", succeeded);
        if (!DPUtil.empty(message)) data.put("message", message);
        data.set("outputs", execution.outputs());
        ArrayNode details = data.putArray("execution");
        for (DAGExecution.NodeExecution item : execution.items().values()) {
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
        JsonNode finalValue = execution.outputs().get(debugId);
        data.set("final", null == finalValue ? DPUtil.toJSON(null) : finalValue);
        return data;
    }

    /**
     * 流查询状态：运行中/失败/已停止
     */
    public Map<String, Object> query(StreamingQuery query) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("submissionId", query.id().toString());
        result.put("name", query.name());
        result.put("runId", query.runId().toString());
        if (!query.isActive()) {
            Object exception = query.exception().isEmpty() ? null : query.exception().get();
            result.put("driverState", null == exception ? "CANCELED" : "FAILED");
            if (exception instanceof Throwable cause) {
                result.put("exception", null == cause.getMessage() ? cause.getClass().getSimpleName() : cause.getMessage());
            }
            return result;
        }
        result.put("driverState", "RUNNING");
        return result;
    }

    public List<Double> random() {
        return withLocalSession(TestUnit::random);
    }

    public Map<String, Object> dataset(JsonNode options) {
        return withLocalSession(session -> DatasetUnit.dataset(session, options));
    }

    public Map<String, Object> visualize(JsonNode dataset, JsonNode options, JsonNode levels) {
        return withLocalSession(session ->
                VisualizeUnit.visualize(session, dataset, options, levels));
    }

    public Map<String, Object> matrix(JsonNode dataset, JsonNode options) {
        return withLocalSession(session -> MatrixUnit.matrix(session, dataset, options));
    }

    private <T> T withLocalSession(Function<SparkSession, T> action) {
        runtimeLock.readLock().lock();
        try (SparkService.Lease lease = sparkService.acquire()) {
            return action.apply(lease.session());
        } finally {
            runtimeLock.readLock().unlock();
        }
    }

    public Map<String, Object> clusterTest(JsonNode content) {
        return SparkClusterClient.test(remoteCluster(content));
    }

    /**
     * 作业入口和 Jar 属于计算服务部署配置；服务级 Jar 配置优先于集群历史配置。
     */
    private ObjectNode remoteCluster(JsonNode cluster) {
        ObjectNode result = cluster.isObject() ? ((ObjectNode) cluster).deepCopy() : DPUtil.objectNode();
        result.put("jar", jobJar);
        result.put("entryClass", SparkClusterClient.ENTRY_CLASS);
        return result;
    }

    public Map<String, Object> jobStatus(JsonNode content, String jobId) {
        if (!"remote".equals(content.at("/mode").asText(""))) {
            LocalBatchJob job = batchJobs.get(jobId);
            if (null != job) return ApiUtil.result(0, null, job.status());
            if (queries.containsKey(jobId)) {
                return ApiUtil.result(0, null, query(queries.get(jobId)));
            }
            ObjectNode missing = DPUtil.objectNode();
            missing.put("submissionId", jobId);
            missing.put("driverState", "NOT_FOUND");
            missing.put("state", "NOT_FOUND");
            missing.put("message", "本地作业不存在或计算服务已重启");
            return ApiUtil.result(0, null, missing);
        }
        return SparkClusterClient.status(content, jobId);
    }

    public Map<String, Object> jobCancel(JsonNode content, String jobId) {
        if (!"remote".equals(content.at("/mode").asText(""))) {
            LocalBatchJob job = batchJobs.get(jobId);
            if (null != job) {
                job.cancel();
                try (SparkService.Lease lease = sparkService.acquire()) {
                    lease.session().sparkContext().cancelJobGroup(jobId);
                }
                return ApiUtil.result(0, null, job.status());
            }
            if (queries.containsKey(jobId)) {
                StreamingQuery query = queries.get(jobId);
                try {
                    query.stop();
                } catch (Exception e) {
                    return ApiUtil.result(5001, "停止流查询失败", e.getMessage());
                }
                return ApiUtil.result(0, null, query(query));
            }
        }
        return SparkClusterClient.cancel(content, jobId);
    }

    public Map<String, Object> jobLog(
            JsonNode content, String jobId, String logType, Integer byteLength) {
        return SparkClusterClient.jobLog(content, jobId, logType, byteLength);
    }

    /**
     * 手动重建本地内嵌 SparkContext，确保插件 JAR 及其类加载器被释放。
     * 有活动本地请求、批处理或流查询时拒绝执行，避免隐式中断作业。
     */
    public Map<String, Object> restartLocalRuntime() {
        if (!runtimeLock.writeLock().tryLock()) {
            return ApiUtil.result(409, "本地 Spark 正忙，请等待当前请求结束", null);
        }
        try {
            evictFinishedJobs();
            long activeBatch = batchJobs.values().stream()
                    .distinct().filter(LocalBatchJob::running).count();
            long activeStream = queries.values().stream()
                    .filter(StreamingQuery::isActive).count();
            queries.entrySet().removeIf(entry -> !entry.getValue().isActive());
            if (activeBatch > 0 || activeStream > 0) {
                ObjectNode data = DPUtil.objectNode();
                data.put("activeBatch", activeBatch);
                data.put("activeStream", activeStream);
                return ApiUtil.result(409,
                        "存在运行中的本地 Spark 批处理或流查询，暂不能重启", data);
            }
            SparkService.RuntimeStatus status = sparkService.restart();
            if (null == status) {
                return ApiUtil.result(409, "本地 Spark 正在处理其他请求，请稍后重试", null);
            }
            ObjectNode data = DPUtil.objectNode();
            data.put("generation", status.generation());
            data.put("startedTime", status.startedTime());
            data.put("running", status.running());
            return ApiUtil.result(0, "本地 SparkContext 已重启", data);
        } catch (Exception e) {
            return ApiUtil.result(500, "重启本地 SparkContext 失败", exceptionMessage(e));
        } finally {
            runtimeLock.writeLock().unlock();
        }
    }

    @PreDestroy
    public void destroy() {
        batchJobs.values().forEach(LocalBatchJob::cancel);
        queries.values().forEach(query -> {
            try {
                if (query.isActive()) query.stop();
            } catch (Exception ignored) {
                // 服务关闭阶段继续释放剩余资源。
            }
        });
        queries.clear();
        batchExecutor.shutdownNow();
    }

    /**
     * 单个本地 Spark 批处理任务的状态。终态保留一段时间，供作业监控和页面同步读取。
     */
    private static final class LocalBatchJob {
        private final String id;
        private final String name;
        private final long startedTime = System.currentTimeMillis();
        private volatile String state = STATE_RUNNING;
        private volatile String message = "";
        private volatile String webUrl = "";
        private volatile long endedTime;
        private volatile boolean cancelled;
        private volatile Future<?> future;

        private LocalBatchJob(String id, String name) {
            this.id = id;
            this.name = name;
        }

        private void setFuture(Future<?> future) {
            this.future = future;
        }

        private boolean isCancelled() {
            return cancelled;
        }

        private boolean running() {
            return STATE_RUNNING.equals(state);
        }

        private synchronized void finish(String state, String message) {
            if (cancelled) state = STATE_CANCELLED;
            this.state = state;
            if (!DPUtil.empty(message)) this.message = message;
            this.endedTime = System.currentTimeMillis();
        }

        private synchronized void cancel() {
            if (endedTime > 0L) return;
            cancelled = true;
            if (STATE_RUNNING.equals(state)) state = STATE_CANCELLED;
            endedTime = System.currentTimeMillis();
            Future<?> current = future;
            if (null != current) current.cancel(true);
        }

        private boolean canEvict(long now) {
            long ended = endedTime;
            return ended > 0L && now - ended > LOCAL_JOB_RETENTION_MS;
        }

        private ObjectNode status() {
            ObjectNode result = DPUtil.objectNode();
            result.put("submissionId", id);
            result.put("jobId", id);
            result.put("name", name);
            result.put("driverState", state);
            result.put("state", state);
            result.put("startedTime", startedTime);
            result.put("endedTime", endedTime);
            if (!DPUtil.empty(message)) result.put("message", message);
            if (!DPUtil.empty(webUrl)) result.put("webUrl", webUrl);
            return result;
        }
    }

}
