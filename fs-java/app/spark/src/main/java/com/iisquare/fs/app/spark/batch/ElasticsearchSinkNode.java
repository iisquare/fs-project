package com.iisquare.fs.app.spark.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.app.spark.util.SparkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.sink.AbstractElasticsearchSink;
import org.apache.spark.sql.Dataset;
import org.elasticsearch.spark.rdd.api.java.JavaEsSpark;
import org.elasticsearch.spark.sql.api.java.JavaEsSparkSQL;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * @see(https://www.elastic.co/guide/en/elasticsearch/hadoop/current/configuration.html)
 */
public class ElasticsearchSinkNode extends AbstractElasticsearchSink<Void> {

    String resource;
    Map<String, String> config = new LinkedHashMap<>();

    @Override
    public DAGType<Void> outputType() {
        return SparkTypes.VOID;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        resource = options.at("/collection").asText();
        config.put("es.nodes", options.at("/servers").asText());
        config.put("es.nodes.discovery", "false"); // default true
        config.put("es.nodes.wan.only", "true"); // default false
        config.put("es.net.http.auth.user", options.at("/username").asText());
        config.put("es.net.http.auth.pass", options.at("/password").asText());
        config.put("es.index.auto.create", "yes"); // default yes
        String mode = options.at("/mode").asText("index").toLowerCase(java.util.Locale.ROOT);
        if (!java.util.Arrays.asList("index", "create", "update", "upsert").contains(mode)) {
            return false;
        }
        config.put("es.write.operation", mode);
        String idField = options.at("/idField").asText();
        if (!"index".equals(mode) && DPUtil.empty(idField)) return false;
        if (!DPUtil.empty(idField)) config.put("es.mapping.id", idField); // default none
        config.put("es.batch.size.entries", options.at("/batchSize").asText("1000")); // default 1000
        config.put("es.batch.write.refresh", "true"); // default true
        return true;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Void process() {
        // 上游既可能是 Dataset<Row>（index/upsert 等），也可能是 Dataset<String>（format=json），
        // 类型令牌只校验到 Dataset，具体写入分支在此区分
        Dataset dataset = SparkUtil.union(inputs(SparkTypes.DATASET));
        write(dataset);
        return null;
    }

    /**
     * 写入一个已物化的批次。流式节点在 foreachBatch 中复用同一套写入语义。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    protected void write(Dataset dataset) {
        if (null == dataset) return;
        if ("json".equals(options.at("/format").asText())) {
            JavaEsSpark.saveJsonToEs(dataset.toJavaRDD(), resource, config);
        } else {
            JavaEsSparkSQL.saveToEs(dataset, resource, config);
        }
    }

}
