package com.iisquare.fs.app.flink.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.flink.core.FlinkRunner;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGSource;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.util.DAGHttpUtil;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.java.typeutils.RowTypeInfo;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.types.Row;

import java.util.*;

/**
 * 远程 HTTP JSON 接口读取节点。
 *
 * HTTP 请求是有界的，因此该节点用于批处理；响应记录会推断 RowTypeInfo，
 * 便于下游过滤、字段映射和 Flink SQL 节点直接使用。
 */
public class HttpSourceNode extends DAGSource<DataStream<Row>> {

    private static final int STRING = 0;
    private static final int BOOLEAN = 1;
    private static final int LONG = 2;
    private static final int DOUBLE = 3;
    private static final int JSON = 4;

    @Override
    public DAGType<DataStream<Row>> outputType() {
        return FlinkTypes.DATASTREAM;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        return !options.at("/url").asText("").trim().isEmpty();
    }

    @Override
    public DataStream<Row> process() throws Exception {
        DAGHttpUtil.Response response = DAGHttpUtil.execute(options);
        JsonNode data = DAGHttpUtil.responseData(options, response);
        List<JsonNode> records = DAGHttpUtil.records(data);
        int debugLimit = options.at("/debugLimit").asInt(0);
        int limit = DAGHttpUtil.limit(options, 0);
        if (debugLimit > 0) limit = limit > 0 ? Math.min(limit, debugLimit) : debugLimit;
        if (limit > 0 && records.size() > limit) {
            records = new ArrayList<>(records.subList(0, limit));
        }
        Schema schema = schema(records);
        List<Row> rows = new ArrayList<>(records.size());
        for (JsonNode record : records) rows.add(schema.row(record));
        return runner(FlinkRunner.class).environment()
                .fromCollection(rows, schema.type())
                .setParallelism(parallelism)
                .name(getClass().getSimpleName());
    }

    static Schema schema(List<JsonNode> records) {
        LinkedHashMap<String, Integer> fields = new LinkedHashMap<>();
        for (JsonNode record : records) {
            if (null == record || !record.isObject()) continue;
            record.fields().forEachRemaining(entry -> {
                int kind = kind(entry.getValue());
                Integer current = fields.get(entry.getKey());
                fields.put(entry.getKey(), current == null ? kind : merge(current, kind));
            });
        }
        if (fields.isEmpty()) fields.put("value", STRING);
        return new Schema(fields);
    }

    private static int kind(JsonNode value) {
        if (null == value || value.isNull() || value.isMissingNode()) return -1;
        if (value.isBoolean()) return BOOLEAN;
        if (value.isIntegralNumber()) return LONG;
        if (value.isFloatingPointNumber()) return DOUBLE;
        if (value.isObject() || value.isArray()) return JSON;
        return STRING;
    }

    private static int merge(int left, int right) {
        if (left < 0) return right;
        if (right < 0 || left == right) return left;
        if ((left == LONG || left == DOUBLE) && (right == LONG || right == DOUBLE)) return DOUBLE;
        return STRING;
    }

    static final class Schema {
        private final LinkedHashMap<String, Integer> fields;

        private Schema(LinkedHashMap<String, Integer> fields) {
            this.fields = fields;
        }

        RowTypeInfo type() {
            TypeInformation<?>[] types = new TypeInformation<?>[fields.size()];
            String[] names = new String[fields.size()];
            int index = 0;
            for (Map.Entry<String, Integer> entry : fields.entrySet()) {
                names[index] = entry.getKey();
                types[index] = type(entry.getValue());
                index++;
            }
            return new RowTypeInfo(types, names);
        }

        Row row(JsonNode record) {
            Row row = new Row(fields.size());
            int index = 0;
            for (Map.Entry<String, Integer> entry : fields.entrySet()) {
                JsonNode value = record.isObject() ? record.get(entry.getKey()) : null;
                if ("value".equals(entry.getKey()) && !record.isObject()) value = record;
                row.setField(index++, value(value, entry.getValue()));
            }
            return row;
        }

        private TypeInformation<?> type(int kind) {
            switch (kind) {
                case BOOLEAN:
                    return Types.BOOLEAN;
                case LONG:
                    return Types.LONG;
                case DOUBLE:
                    return Types.DOUBLE;
                case JSON:
                    return Types.GENERIC(JsonNode.class);
                default:
                    return Types.STRING;
            }
        }

        private Object value(JsonNode value, int kind) {
            if (null == value || value.isNull() || value.isMissingNode()) return null;
            switch (kind) {
                case BOOLEAN:
                    return value.asBoolean();
                case LONG:
                    return value.asLong();
                case DOUBLE:
                    return value.asDouble();
                case JSON:
                    return value;
                default:
                    return value.isValueNode() ? value.asText("") : DPUtil.stringify(value);
            }
        }
    }
}
