package com.iisquare.fs.app.flink.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGSink;
import com.iisquare.fs.base.dag.core.DAGNode;
import com.iisquare.fs.base.dag.core.DAGRunner;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import org.apache.flink.api.java.typeutils.RowTypeInfo;
import org.apache.flink.core.execution.JobClient;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.table.api.bridge.java.StreamTableEnvironment;
import org.apache.flink.types.Row;
import org.apache.flink.util.CloseableIterator;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Flink 执行器（流批统一）。
 *
 * Flink 2.x 移除了 DataSet API，流批均基于 DataStream API，通过执行环境上的
 * RuntimeExecutionMode（STREAMING/BATCH）区分；批处理场景的 SQL 算子借助 Table API 完成。
 *
 * 节点调试会在目标 DataStream 上挂载 Flink 官方的 Collect Sink，执行作业并采样
 * 真实数据；流作业达到预览条数或等待超时后取消，避免阻塞调试请求。
 */
public class FlinkRunner extends DAGRunner {

    private static final List<String> LIMIT_SOURCES = Arrays.asList("JDBCSource", "HttpSource", "Jar");
    private static final int DEFAULT_DEBUG_TIMEOUT_MS = 10000;
    private static final int DEBUG_IDLE_TIMEOUT_MS = 1000;
    private final StreamExecutionEnvironment environment;
    private StreamTableEnvironment tableEnvironment;

    public FlinkRunner(StreamExecutionEnvironment environment, JsonNode diagram, Map<String, Class<? extends DAGNode<?>>> nodes) {
        super(diagram, nodes);
        this.environment = environment;
    }

    public StreamExecutionEnvironment environment() {
        return environment;
    }

    public JsonNode diagram() {
        return diagram;
    }

    /**
     * 批处理 SQL 算子使用的 Table 环境，按需创建并复用
     */
    public StreamTableEnvironment table() {
        if (null == tableEnvironment) {
            tableEnvironment = StreamTableEnvironment.create(environment);
        }
        return tableEnvironment;
    }

    public boolean isBatch() {
        return "batch".equals(diagram.at("/model").asText(""));
    }

    @Override
    protected void validate(Map<String, DAGNode<?>> nodes) {
        FlinkContractUtil.validate(nodes);
    }

    public int debugLimit() {
        int defaultLimit = isDebug() ? 20 : 0;
        int limit = diagram.at("/debugLimit").asInt(defaultLimit);
        return Math.max(0, Math.min(limit, 1000));
    }

    public int debugTimeout() {
        int timeout = diagram.at("/debugTimeout").asInt(DEFAULT_DEBUG_TIMEOUT_MS);
        return Math.max(1000, Math.min(timeout, 60000));
    }

    /**
     * 调试目标节点是 DataStream 时，执行作业并采集真实记录。
     * 目标节点由 DAG 拓扑顺序最后执行，此时上游整条 DataStream 图已经构建完成。
     */
    @Override
    protected JsonNode describe(DAGNode<?> node) {
        Object result = node.result();
        if (isDebug() && node.getId().equals(debugId) && result instanceof DataStream<?> stream) {
            try {
                return collect(stream);
            } catch (Exception e) {
                throw new IllegalStateException("采集流式调试数据失败：" + e.getMessage(), e);
            }
        }
        if (isDebug() && node.getId().equals(debugId) && node instanceof DAGSink<?>) {
            try {
                return executeSink();
            } catch (Exception e) {
                throw new IllegalStateException("执行流式调试写入节点失败：" + e.getMessage(), e);
            }
        }
        return super.describe(node);
    }

    private JsonNode collect(DataStream<?> stream) throws Exception {
        int limit = Math.max(1, debugLimit());
        int timeout = debugTimeout();
        long deadline = System.currentTimeMillis() + timeout;
        ArrayNode rows = DPUtil.arrayNode();
        ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "fs-flink-debug-collect");
            thread.setDaemon(true);
            return thread;
        });
        CloseableIterator<?> iterator = null;
        JobClient client = null;
        boolean timedOut = false;
        boolean completed = false;
        try {
            iterator = stream.collectAsync();
            client = environment.executeAsync("fs-flink-debug-" + debugId);
            while (rows.size() < limit) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    timedOut = true;
                    break;
                }
                long wait = rows.isEmpty() ? remaining : Math.min(DEBUG_IDLE_TIMEOUT_MS, remaining);
                Future<Boolean> next = executor.submit(iterator::hasNext);
                boolean available;
                try {
                    available = next.get(wait, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    next.cancel(true);
                    timedOut = rows.isEmpty();
                    break;
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    throw cause instanceof Exception exception ? exception : e;
                }
                if (!available) {
                    completed = true;
                    break;
                }
                rows.add(preview(iterator.next(), stream.getType()));
            }
        } finally {
            if (null != client) {
                try {
                    client.cancel();
                } catch (Exception ignored) {
                    // 采样完成后尽力取消本地作业
                }
            }
            if (null != iterator) {
                try {
                    iterator.close();
                } catch (Exception ignored) {
                    // 作业已取消时，关闭结果迭代器可能收到断连异常
                }
            }
            executor.shutdownNow();
        }
        ObjectNode result = DPUtil.objectNode();
        result.set("rows", rows);
        result.put("limit", limit);
        if (rows.isEmpty()) {
            result.put("preview", timedOut
                    ? "在 " + timeout + " ms 内未收到数据，请检查 Kafka 消费位置、主题分区和消息生产情况"
                    : "流作业已结束，未产生数据");
        } else if (completed) {
            result.put("preview", "流作业已结束，共采集 " + rows.size() + " 条数据");
        }
        return result;
    }

    /**
     * Sink 节点没有可采集的返回值，调试时直接执行已构建的写入图。
     * 流作业执行到超时后取消，批作业则在自然结束后返回。
     */
    private JsonNode executeSink() throws Exception {
        int timeout = debugTimeout();
        long started = System.currentTimeMillis();
        JobClient client = null;
        boolean completed = false;
        try {
            client = environment.executeAsync("fs-flink-debug-" + debugId);
            try {
                client.getJobExecutionResult().get(timeout, TimeUnit.MILLISECONDS);
                completed = true;
            } catch (TimeoutException ignored) {
                // 无界流不会自然结束，采样窗口到期后主动取消
            }
        } finally {
            if (null != client) {
                try {
                    client.cancel();
                } catch (Exception ignored) {
                    // 作业已自然结束时取消可能返回异常
                }
            }
        }
        ObjectNode result = DPUtil.objectNode();
        result.put("elapsedMs", System.currentTimeMillis() - started);
        result.put("preview", completed
                ? "调试写入作业已执行完成"
                : "调试写入作业已执行 " + timeout + " ms，随后自动取消");
        return result;
    }

    private JsonNode preview(Object value, TypeInformation<?> type) {
        if (null == value) return DPUtil.toJSON(null);
        if (value instanceof JsonNode json) return json;
        if (value instanceof Row row && type instanceof RowTypeInfo rowType) {
            return FlinkUtil.row2json(rowType, row);
        }
        if (value instanceof String || value instanceof Number || value instanceof Boolean
                || value instanceof Map || value instanceof Collection) {
            return DPUtil.toJSON(value);
        }
        return DPUtil.toJSON(value.toString());
    }

    @Override
    public com.iisquare.fs.base.dag.core.DAGExecution execute() {
        if ((isDebug() || diagram.has("debugLimit")) && diagram instanceof ObjectNode root) {
            JsonNode nodes = root.get("nodes");
            if (null != nodes && nodes.isArray()) {
                int limit = debugLimit();
                for (JsonNode item : nodes) {
                    if (!item.isObject() || !LIMIT_SOURCES.contains(item.at("/type").asText())) continue;
                    ObjectNode options = ((ObjectNode) item).withObject("options");
                    if (limit > 0) {
                        options.put("debugLimit", limit);
                    } else {
                        options.remove("debugLimit");
                    }
                }
            }
        }
        return super.execute();
    }

}
