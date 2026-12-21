package com.iisquare.fs.app.spark.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkRunner;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.base.dag.core.DAGSource;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.util.DAGHttpUtil;
import org.apache.spark.api.java.JavaSparkContext;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;

import java.util.ArrayList;
import java.util.List;

/**
 * 远程 HTTP JSON 接口读取节点。
 *
 * 请求只执行一次并在 Driver 端解析响应，随后按 dataField 提取数组/对象并转换为 Dataset。
 */
public class HttpSourceNode extends DAGSource<Dataset<Row>> {

    @Override
    public DAGType<Dataset<Row>> outputType() {
        return SparkTypes.DATASET;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        return !options.at("/url").asText("").trim().isEmpty();
    }

    @Override
    public Dataset<Row> process() throws Exception {
        DAGHttpUtil.Response response = DAGHttpUtil.execute(options);
        JsonNode data = DAGHttpUtil.responseData(options, response);
        List<JsonNode> records = DAGHttpUtil.records(data);
        int debugLimit = options.at("/debugLimit").asInt(0);
        int limit = DAGHttpUtil.limit(options, 0);
        if (debugLimit > 0) limit = limit > 0 ? Math.min(limit, debugLimit) : debugLimit;
        if (limit > 0 && records.size() > limit) records = new ArrayList<>(records.subList(0, limit));
        // 与 Flink 侧保持一致：空响应也提供 value 列，避免下游固定结构节点拿到零列表。
        if (records.isEmpty()) {
            return runner(SparkRunner.class).session().emptyDataFrame()
                    .selectExpr("CAST(NULL AS STRING) AS value")
                    .limit(0);
        }
        List<String> lines = new ArrayList<>(records.size());
        for (JsonNode record : records) lines.add(record.toString());
        int slices = Math.min(Math.max(1, parallelism), lines.size());
        JavaSparkContext context = JavaSparkContext.fromSparkContext(
                runner(SparkRunner.class).session().sparkContext());
        Dataset<Row> dataset = runner(SparkRunner.class).session().read().json(
                context.parallelize(lines, slices));
        return dataset;
    }
}
