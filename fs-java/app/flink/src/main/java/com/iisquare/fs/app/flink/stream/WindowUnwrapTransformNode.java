package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkRunner;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.app.flink.util.DAGElementUtil;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.transform.AbstractConvertTransform;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;

import java.util.ArrayList;
import java.util.List;

/**
 * 将 WindowTransform 输出的窗口批次信封显式展开为逐条明细。
 *
 * 这是一个真正改变数据形态的转换节点：1 个窗口信封输出 0..N 条记录。
 * 下游的过滤、字段映射和普通 Sink 只看到展开后的业务记录，不感知窗口信封。
 */
public class WindowUnwrapTransformNode extends AbstractConvertTransform<DataStream<Object>> {

    private boolean includeMetadata;
    private String metadataPrefix;

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        includeMetadata = options.at("/includeMetadata").asBoolean(false);
        String prefix = options.at("/metadataPrefix").asText("__window_").trim();
        metadataPrefix = prefix.isEmpty() ? "__window_" : prefix;
        return true;
    }

    @Override
    public DAGType<DataStream<Object>> outputType() {
        return FlinkTypes.DATASTREAM_OBJECT;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public DataStream<Object> process() {
        FlinkRunner runner = runner(FlinkRunner.class);
        if (runner.isBatch()) {
            throw new IllegalArgumentException("窗口展开节点仅支持Flink流处理");
        }
        DataStream<Object> stream = FlinkUtil.union(inputs());
        if (null == stream) throw new IllegalArgumentException("窗口展开节点缺少上游窗口数据");
        SingleOutputStreamOperator<ObjectNode> result = stream
                .process(new UnwrapFunction(includeMetadata, metadataPrefix))
                .returns(Types.GENERIC(ObjectNode.class))
                .name(getClass().getSimpleName())
                .setParallelism(parallelism);
        return (DataStream<Object>) (DataStream<?>) result;
    }

    static List<ObjectNode> unwrap(JsonNode envelope, boolean includeMetadata, String prefix) {
        if (null == envelope || !envelope.isObject()) {
            throw new IllegalArgumentException("窗口展开节点要求上游数据为窗口信封对象");
        }
        JsonNode items = envelope.get("items");
        if (null == items || !items.isArray()) {
            throw new IllegalArgumentException("窗口信封缺少 items 数组");
        }
        String actualPrefix = null == prefix || prefix.trim().isEmpty()
                ? "__window_" : prefix.trim();
        List<ObjectNode> result = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            ObjectNode record;
            if (item.isObject()) {
                record = (ObjectNode) item.deepCopy();
            } else {
                record = DPUtil.objectNode();
                record.set("value", item == null ? null : item.deepCopy());
            }
            if (includeMetadata) copyMetadata(envelope, record, actualPrefix);
            result.add(record);
        }
        return result;
    }

    private static void copyMetadata(JsonNode envelope, ObjectNode record, String prefix) {
        copyIfPresent(envelope, record, "windowStart", prefix + "windowStart");
        copyIfPresent(envelope, record, "windowEnd", prefix + "windowEnd");
        copyIfPresent(envelope, record, "windowKey", prefix + "windowKey");
        copyIfPresent(envelope, record, "windowSize", prefix + "windowSize");
        copyIfPresent(envelope, record, "timeMode", prefix + "timeMode");
        copyIfPresent(envelope, record, "count", prefix + "count");
    }

    private static void copyIfPresent(
            JsonNode envelope, ObjectNode record, String sourceField, String targetField) {
        JsonNode value = envelope.get(sourceField);
        if (null == value || value.isNull() || record.has(targetField)) return;
        record.set(targetField, value.deepCopy());
    }

    private static final class UnwrapFunction extends ProcessFunction<Object, ObjectNode> {

        private final boolean includeMetadata;
        private final String metadataPrefix;

        private UnwrapFunction(boolean includeMetadata, String metadataPrefix) {
            this.includeMetadata = includeMetadata;
            this.metadataPrefix = metadataPrefix;
        }

        @Override
        public void processElement(
                Object value, Context context, Collector<ObjectNode> out) {
            JsonNode envelope = DAGElementUtil.toJson(value, null);
            for (ObjectNode item : unwrap(envelope, includeMetadata, metadataPrefix)) {
                out.collect(item);
            }
        }
    }
}
