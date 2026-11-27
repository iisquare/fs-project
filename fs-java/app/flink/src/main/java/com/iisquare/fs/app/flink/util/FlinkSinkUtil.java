package com.iisquare.fs.app.flink.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.apache.flink.api.common.functions.MapFunction;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.java.typeutils.RowTypeInfo;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;

/**
 * Flink 写入节点的公共元素转换。
 */
public final class FlinkSinkUtil {

    private FlinkSinkUtil() {
    }

    /**
     * 将 Row、JsonNode、Map 或 JSON 字符串统一成对象 JSON，供各类外部存储映射字段。
     */
    public static DataStream<ObjectNode> object(DataStream<Object> stream) {
        if (null == stream) return null;
        TypeInformation<?> type = stream.getType();
        RowTypeInfo rowType = type instanceof RowTypeInfo ? (RowTypeInfo) type : null;
        return stream
                .map(new ToObjectJson(rowType))
                .returns(Types.GENERIC(ObjectNode.class))
                .name("sink-json");
    }

    public static Object scalar(JsonNode value) {
        if (null == value || value.isNull()) return null;
        if (value.isTextual()) return value.asText();
        if (value.isBoolean()) return value.asBoolean();
        if (value.isIntegralNumber()) return value.longValue();
        if (value.isFloatingPointNumber()) return value.decimalValue();
        return DPUtil.toJSON(value, Object.class);
    }

    private static final class ToObjectJson implements MapFunction<Object, ObjectNode> {

        private final RowTypeInfo rowType;

        private ToObjectJson(RowTypeInfo rowType) {
            this.rowType = rowType;
        }

        @Override
        public ObjectNode map(Object value) {
            JsonNode json = DAGElementUtil.toJson(value, rowType);
            if (!(json instanceof ObjectNode object)) {
                throw new IllegalArgumentException("写入节点要求上游数据为对象结构，当前为："
                        + (null == json ? "null" : json.getNodeType()));
            }
            return object;
        }
    }
}
