package com.iisquare.fs.app.spark.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.app.spark.util.SparkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.sink.AbstractMongoSink;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * @see(https://docs.mongodb.com/spark-connector/current/configuration/)
 */
public class MongoSinkNode extends AbstractMongoSink<Void> {

    public static final String OUTPUT_PREFIX = "spark.mongodb.write.";
    Map<String, String> config;

    @Override
    public DAGType<Void> outputType() {
        return SparkTypes.VOID;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        Map<String, String> config = new LinkedHashMap<>();
        String uri = options.at("/uri").asText();
        if (DPUtil.empty(uri)) {
            uri = "mongodb://";
            String username = options.at("/username").asText();
            if (!DPUtil.empty(username)) {
                uri += username + ":" + options.at("/password").asText() + "@";
            }
            uri += options.at("/hosts").asText() + "/";
        }
        config.put(OUTPUT_PREFIX + "connection.uri", uri);
        String database = options.at("/database").asText();
        String collection = options.at("/collection").asText();
        if (DPUtil.empty(database) || DPUtil.empty(collection)) return false;
        config.put(OUTPUT_PREFIX + "database", database);
        config.put(OUTPUT_PREFIX + "collection", collection);
        int batchSize = options.at("/batchSize").asInt();
        if (batchSize > 0) config.put(OUTPUT_PREFIX + "maxBatchSize", String.valueOf(batchSize));
        String idFieldList = options.at("/idFieldList").asText();
        if (!DPUtil.empty(idFieldList)) config.put(OUTPUT_PREFIX + "idFieldList", idFieldList);
        String operationType = options.at("/operationType").asText("update")
                .toLowerCase(java.util.Locale.ROOT);
        if (!java.util.Arrays.asList("replace", "insert", "update").contains(operationType)) {
            return false;
        }
        config.put(OUTPUT_PREFIX + "operationType", operationType);
        this.config = config;
        return true;
    }

    @Override
    public Void process() throws Exception {
        Dataset<Row> dataset = SparkUtil.union(inputs(SparkTypes.DATASET));
        write(dataset);
        return null;
    }

    /**
     * 写入一个已物化的批次。流式节点在 foreachBatch 中复用同一套写入语义。
     */
    protected void write(Dataset<Row> dataset) {
        if (null == dataset) return;
        dataset.write().format("mongodb").mode("append").options(config).save();
    }
}
