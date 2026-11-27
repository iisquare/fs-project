package com.iisquare.fs.app.spark.stream;

import com.iisquare.fs.app.spark.core.SparkRunner;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.app.spark.util.SparkUtil;
import org.apache.spark.api.java.function.VoidFunction2;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;

/**
 * Elasticsearch 写入节点：批处理直接写入，流处理按 Structured Streaming 微批写入。
 */
public class ElasticsearchSinkNode extends com.iisquare.fs.app.spark.batch.ElasticsearchSinkNode {

    @Override
    public Void process() {
        Dataset<Row> dataset = SparkUtil.union(inputs(SparkTypes.DATASET));
        if (null == dataset) return null;
        SparkRunner runner = runner(SparkRunner.class);
        if (!runner.isStreaming()) {
            write(dataset);
            return null;
        }
        VoidFunction2<Dataset<Row>, Long> writer = (batch, batchId) -> write(batch);
        try {
            SparkSinkUtil.checkpoint(dataset.writeStream().foreachBatch(writer),
                            runner, options, id)
                    .start();
        } catch (Exception e) {
            throw new IllegalStateException("启动Elasticsearch流式写入失败：" + e.getMessage(), e);
        }
        return null;
    }
}
