package com.iisquare.fs.app.flink.core;

import com.iisquare.fs.base.core.util.DPUtil;
import org.apache.flink.configuration.CheckpointingOptions;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.configuration.ExternalizedCheckpointRetention;
import org.apache.flink.core.execution.CheckpointingMode;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.junit.Assert;
import org.junit.Test;

public class FlinkCheckpointUtilTests {

    @Test
    public void appliesAllStreamingCheckpointSettings() {
        StreamExecutionEnvironment environment = new StreamExecutionEnvironment(new Configuration());
        FlinkCheckpointUtil.configure(environment, DPUtil.parseJSON("{" +
                "\"model\":\"stream\",\"checkpoint\":{" +
                "\"enabled\":true,\"path\":\"/tmp/fs-checkpoints\",\"interval\":5000," +
                "\"mode\":\"EXACTLY_ONCE\",\"timeout\":30000,\"minPause\":1000," +
                "\"maxConcurrent\":4,\"tolerableFailures\":2," +
                "\"intervalDuringBacklog\":10000,\"unaligned\":true," +
                "\"maxRetained\":3,\"retention\":\"DELETE_ON_CANCELLATION\"}}"));

        CheckpointConfig checkpoint = environment.getCheckpointConfig();
        Assert.assertTrue(checkpoint.isCheckpointingEnabled());
        Assert.assertEquals(5000L, checkpoint.getCheckpointInterval());
        Assert.assertEquals(CheckpointingMode.EXACTLY_ONCE,
                checkpoint.getCheckpointingConsistencyMode());
        Assert.assertEquals(30000L, checkpoint.getCheckpointTimeout());
        Assert.assertEquals(1000L, checkpoint.getMinPauseBetweenCheckpoints());
        Assert.assertEquals(1, checkpoint.getMaxConcurrentCheckpoints());
        Assert.assertEquals(2, checkpoint.getTolerableCheckpointFailureNumber());
        Assert.assertEquals(10000L, checkpoint.getCheckpointIntervalDuringBacklog());
        Assert.assertTrue(checkpoint.isUnalignedCheckpointsEnabled());
        Assert.assertEquals(ExternalizedCheckpointRetention.DELETE_ON_CANCELLATION,
                checkpoint.getExternalizedCheckpointRetention());
        Assert.assertEquals("file:///tmp/fs-checkpoints",
                environment.getConfiguration().get(CheckpointingOptions.CHECKPOINTS_DIRECTORY));
        Assert.assertEquals(Integer.valueOf(3),
                environment.getConfiguration().get(CheckpointingOptions.MAX_RETAINED_CHECKPOINTS));
    }

    @Test
    public void appliesAtLeastOnceMode() {
        StreamExecutionEnvironment environment = new StreamExecutionEnvironment(new Configuration());
        FlinkCheckpointUtil.configure(environment, DPUtil.parseJSON(
                "{\"model\":\"stream\",\"checkpoint\":{\"enabled\":true,"
                        + "\"mode\":\"AT_LEAST_ONCE\",\"unaligned\":true}}"));
        CheckpointConfig checkpoint = environment.getCheckpointConfig();
        Assert.assertEquals(CheckpointingMode.AT_LEAST_ONCE,
                checkpoint.getCheckpointingConsistencyMode());
        Assert.assertFalse(checkpoint.isUnalignedCheckpointsEnabled());
    }

    @Test
    public void disabledCheckpointingIsAppliedExplicitly() {
        StreamExecutionEnvironment environment = new StreamExecutionEnvironment(new Configuration());
        environment.enableCheckpointing(5000L);
        FlinkCheckpointUtil.configure(environment, DPUtil.parseJSON(
                "{\"model\":\"stream\",\"checkpoint\":{\"enabled\":false}}"));
        Assert.assertFalse(environment.getCheckpointConfig().isCheckpointingEnabled());
    }

    @Test
    public void legacyPathEnablesCheckpointing() {
        Assert.assertTrue(FlinkCheckpointUtil.enabled(DPUtil.parseJSON(
                "{\"checkpoint\":{\"path\":\"hdfs:///fs-bi/checkpoints\"}}")));
        Assert.assertFalse(FlinkCheckpointUtil.enabled(DPUtil.parseJSON(
                "{\"checkpoint\":{\"enabled\":false,\"path\":\"hdfs:///fs-bi/checkpoints\"}}")));
    }

    @Test
    public void batchModeDoesNotEnableCheckpointing() {
        StreamExecutionEnvironment environment = new StreamExecutionEnvironment(new Configuration());
        FlinkCheckpointUtil.configure(environment, DPUtil.parseJSON(
                "{\"model\":\"batch\",\"checkpoint\":{\"enabled\":true}}"));
        Assert.assertFalse(environment.getCheckpointConfig().isCheckpointingEnabled());
    }
}
