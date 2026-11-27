package com.iisquare.fs.app.spark.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkRunner;
import com.iisquare.fs.base.core.util.DPUtil;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.streaming.DataStreamWriter;

/**
 * Spark Structured Streaming 写入节点的公共配置。
 */
final class SparkSinkUtil {

    private SparkSinkUtil() {
    }

    /**
     * 为 foreachBatch 写入生成独立检查点目录，避免同一作业内的多个写入节点争用状态目录。
     */
    static DataStreamWriter<Row> checkpoint(DataStreamWriter<Row> writer, SparkRunner runner,
                                            JsonNode options, String nodeId) {
        String checkpoint = options.at("/checkpoint").asText("");
        if (DPUtil.empty(checkpoint)) {
            String root = runner.diagram().at("/checkpoint/path").asText("");
            String child = "diagram-" + runner.diagram().at("/id").asInt(0)
                    + "/cluster-" + runner.diagram().at("/clusterId").asInt(0)
                    + "/sink-" + safe(nodeId);
            checkpoint = DPUtil.empty(root)
                    ? "file:///tmp/fs-spark-sinks/" + child
                    : join(root, child);
        }
        return writer.option("checkpointLocation", checkpoint);
    }

    private static String safe(String value) {
        return DPUtil.empty(value) ? "sink" : value.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static String join(String root, String child) {
        String base = root.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/" + child;
    }
}
