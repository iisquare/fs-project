package com.iisquare.fs.app.spark.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.app.spark.util.SparkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.transform.AbstractConvertTransform;
import org.apache.spark.api.java.function.MapFunction;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Encoders;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.types.StructType;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

public class JSONStringifyTransformNode extends AbstractConvertTransform<Dataset<String>> {

    @Override
    public DAGType<Dataset<String>> outputType() {
        return SparkTypes.DATASET_JSON;
    }

    @Override
    public Dataset<String> process() {
        Dataset<Row> dataset = SparkUtil.union(inputs(SparkTypes.DATASET));
        StructType schema = dataset.schema();
        Set<String> selectedFields = selectedFields(options.get("fields"));
        return dataset.map((MapFunction<Row, String>) row -> {
            ObjectNode json = SparkUtil.row2json(schema, row);
            if (!selectedFields.isEmpty()) {
                Set<String> currentFields = new LinkedHashSet<>();
                json.fieldNames().forEachRemaining(currentFields::add);
                currentFields.stream()
                        .filter(field -> !selectedFields.contains(field))
                        .forEach(json::remove);
            }
            return DPUtil.stringify(json);
        }, Encoders.STRING());
    }

    /**
     * 空配置表示序列化全部字段；也兼容 JSON 数组和英文逗号分隔的字段名。
     */
    static Set<String> selectedFields(JsonNode fields) {
        Set<String> result = new LinkedHashSet<>();
        if (null == fields || fields.isNull()) return result;
        if (fields.isArray()) {
            for (JsonNode item : fields) {
                String field = item.asText("").trim();
                if (!field.isEmpty()) result.add(field);
            }
            return result;
        }
        if (fields.isTextual()) {
            Arrays.stream(fields.asText("").split("\\s*,\\s*"))
                    .map(String::trim)
                    .filter(field -> !field.isEmpty())
                    .forEach(result::add);
        }
        return result;
    }

}
