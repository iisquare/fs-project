package com.iisquare.fs.app.spark.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.app.spark.util.SparkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGSink;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.util.DAGHttpUtil;
import org.apache.spark.api.java.JavaRDD;
import org.apache.spark.api.java.function.VoidFunction;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * HTTP 数据写入节点。
 *
 * payloadMode=record 时逐条请求；payloadMode=batch 时按 batchSize 将多条记录组成 JSON 数组请求。
 */
public class HttpSinkNode extends DAGSink<Void> {

    @Override
    public DAGType<Void> outputType() {
        return SparkTypes.VOID;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        if (options.at("/url").asText("").trim().isEmpty()) return false;
        String mode = options.at("/payloadMode").asText("record").trim().toLowerCase(Locale.ROOT);
        return "record".equals(mode) || "batch".equals(mode);
    }

    @Override
    public Void process() {
        Dataset<Row> dataset = SparkUtil.union(inputs(SparkTypes.DATASET));
        write(dataset);
        return null;
    }

    protected void write(Dataset<Row> dataset) {
        if (null == dataset) return;
        JavaRDD<String> lines = dataset.toJSON().toJavaRDD();
        String request = options.toString();
        String mode = options.at("/payloadMode").asText("record").trim().toLowerCase(Locale.ROOT);
        String payloadField = options.at("/payloadField").asText("").trim();
        int batchSize = Math.max(1, Math.min(100000, options.at("/batchSize").asInt(1)));
        int retries = Math.max(0, Math.min(10, options.at("/retryCount").asInt(0)));
        lines.foreachPartition(new HttpPartitionWriter(
                request, mode, payloadField, batchSize, retries));
    }

    private static final class HttpPartitionWriter implements VoidFunction<Iterator<String>>, Serializable {
        private final String request;
        private final String mode;
        private final String payloadField;
        private final int batchSize;
        private final int retries;

        private HttpPartitionWriter(String request, String mode, String payloadField,
                                    int batchSize, int retries) {
            this.request = request;
            this.mode = mode;
            this.payloadField = payloadField;
            this.batchSize = batchSize;
            this.retries = retries;
        }

        @Override
        public void call(Iterator<String> iterator) {
            List<JsonNode> records = new ArrayList<>();
            while (iterator.hasNext()) {
                JsonNode record = DPUtil.parseJSON(iterator.next());
                if (null == record) continue;
                records.add(record);
                if ("record".equals(mode) || records.size() >= batchSize) {
                    flush(records);
                    records.clear();
                }
            }
            if (!records.isEmpty()) flush(records);
        }

        private void flush(List<JsonNode> records) {
            JsonNode payload;
            if ("batch".equals(mode)) {
                ArrayNode array = DPUtil.arrayNode();
                records.forEach(array::add);
                payload = array;
            } else {
                payload = records.get(0);
            }
            if (!payloadField.isEmpty()) {
                payload = DPUtil.objectNode().set(payloadField, payload);
            }
            JsonNode requestOptions = DPUtil.parseJSON(request);
            JsonNode target = DAGHttpUtil.withJsonPayload(requestOptions, payload);
            Exception failure = null;
            for (int attempt = 0; attempt <= retries; attempt++) {
                try {
                    DAGHttpUtil.Response response = DAGHttpUtil.execute(target);
                    DAGHttpUtil.responseData(target, response, false);
                    return;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("HTTP 写入被中断", interrupted);
                } catch (Exception e) {
                    failure = e;
                    if (attempt < retries) {
                        try {
                            Thread.sleep(200L * (attempt + 1));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException("HTTP 写入被中断", interrupted);
                        }
                    }
                }
            }
            throw new IllegalStateException("HTTP 数据写入失败：" + failure.getMessage(), failure);
        }
    }
}
