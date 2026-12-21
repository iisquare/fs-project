package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.app.flink.sink.AbstractBatchSink;
import com.iisquare.fs.app.flink.util.FlinkSinkUtil;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGSink;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.util.DAGHttpUtil;
import org.apache.flink.api.connector.sink2.WriterInitContext;
import org.apache.flink.streaming.api.datastream.DataStream;

import java.util.List;
import java.util.Locale;

/**
 * HTTP 数据写入节点，批量模式按批大小和刷新超时发送。
 */
public class HttpSinkNode extends DAGSink<Void> {

    private long flushInterval;

    @Override
    public DAGType<Void> outputType() {
        return FlinkTypes.VOID;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        if (options.at("/url").asText("").trim().isEmpty()) return false;
        String mode = options.at("/payloadMode").asText("record").trim().toLowerCase(Locale.ROOT);
        long configuredInterval = options.at("/flushInterval").asLong(5000L);
        flushInterval = configuredInterval <= 0L
                ? 5000L : Math.min(86400000L, configuredInterval);
        return "record".equals(mode) || "batch".equals(mode);
    }

    @Override
    public Void process() {
        DataStream<Object> stream = FlinkUtil.union(inputs());
        if (null == stream) return null;
        String mode = options.at("/payloadMode").asText("record").trim().toLowerCase(Locale.ROOT);
        String payloadField = options.at("/payloadField").asText("").trim();
        int batchSize = Math.max(1, Math.min(100000, options.at("/batchSize").asInt(1)));
        if ("record".equals(mode)) batchSize = 1;
        int retries = Math.max(0, Math.min(10, options.at("/retryCount").asInt(0)));
        FlinkSinkUtil.object(stream)
                .sinkTo(new HttpSink(options.toString(), mode, payloadField,
                        batchSize, flushInterval, retries))
                .name(getClass().getSimpleName())
                .setParallelism(parallelism);
        return null;
    }

    private static final class HttpSink extends AbstractBatchSink<ObjectNode> {

        private final String request;
        private final String mode;
        private final String payloadField;
        private final int retries;

        private HttpSink(String request, String mode, String payloadField,
                         int batchSize, long flushInterval, int retries) {
            super(batchSize, flushInterval);
            this.request = request;
            this.mode = mode;
            this.payloadField = payloadField;
            this.retries = retries;
        }

        @Override
        protected BatchWriter<ObjectNode> newWriter(
                WriterInitContext context, int batchSize, long flushInterval) {
            return new HttpWriter(context, request, mode, payloadField,
                    batchSize, flushInterval, retries);
        }
    }

    private static final class HttpWriter extends AbstractBatchSink.BatchWriter<ObjectNode> {

        private final String request;
        private final String mode;
        private final String payloadField;
        private final int retries;

        private HttpWriter(WriterInitContext context, String request, String mode,
                           String payloadField, int batchSize, long flushInterval, int retries) {
            super(context, batchSize, flushInterval);
            this.request = request;
            this.mode = mode;
            this.payloadField = payloadField;
            this.retries = retries;
        }

        @Override
        protected void writeBatch(List<ObjectNode> batch) throws Exception {
            JsonNode payload;
            if ("batch".equals(mode)) {
                ArrayNode array = DPUtil.arrayNode();
                batch.forEach(array::add);
                payload = array;
            } else {
                payload = batch.get(0);
            }
            if (!payloadField.isEmpty()) {
                payload = DPUtil.objectNode().set(payloadField, payload);
            }
            JsonNode options = DPUtil.parseJSON(request);
            JsonNode target = DAGHttpUtil.withJsonPayload(options, payload);
            Exception failure = null;
            for (int attempt = 0; attempt <= retries; attempt++) {
                try {
                    DAGHttpUtil.Response response = DAGHttpUtil.execute(target);
                    DAGHttpUtil.responseData(target, response, false);
                    return;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                } catch (Exception e) {
                    failure = e;
                    if (attempt < retries) {
                        try {
                            Thread.sleep(200L * (attempt + 1));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw interrupted;
                        }
                    }
                }
            }
            throw new IllegalStateException("HTTP 数据写入失败：" + failure.getMessage(), failure);
        }
    }
}
