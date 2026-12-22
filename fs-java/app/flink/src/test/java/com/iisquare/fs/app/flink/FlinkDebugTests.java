package com.iisquare.fs.app.flink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkRunner;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGExecution;
import com.iisquare.fs.base.dag.core.DAGNode;
import com.iisquare.fs.base.dag.core.DAGSink;
import com.iisquare.fs.base.dag.core.DAGType;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.sink.SinkFunction;
import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

public class FlinkDebugTests {

    @Test
    public void streamDebugCollectsActualRecords() throws Exception {
        StreamExecutionEnvironment environment = StreamExecutionEnvironment.createLocalEnvironment(1);
        try {
            ObjectNode diagram = DPUtil.objectNode();
            diagram.put("model", "stream");
            diagram.put("debug", "source");
            diagram.put("debugLimit", 2);
            ObjectNode source = diagram.putArray("nodes").addObject();
            source.put("id", "source");
            source.put("type", "DebugCollectionSource");
            source.put("name", "source");
            diagram.putArray("edges");

            FlinkRunner runner = new FlinkRunner(environment, diagram,
                    Map.of("DebugCollectionSource", DebugCollectionSourceNode.class));
            DAGExecution execution = runner.debug("source").execute();

            JsonNode preview = execution.item("source").getPreview();
            assertEquals(2, preview.at("/rows").size());
            assertEquals("hello", preview.at("/rows/0/message").asText());
            assertEquals("world", preview.at("/rows/1/message").asText());
        } finally {
            environment.close();
        }
    }

    @Test
    public void streamDebugExecutesSelectedSink() throws Exception {
        StreamExecutionEnvironment environment = StreamExecutionEnvironment.createLocalEnvironment(1);
        CountingSink.count.set(0);
        try {
            ObjectNode diagram = DPUtil.objectNode();
            diagram.put("model", "stream");
            diagram.put("debug", "sink");
            diagram.put("debugLimit", 2);
            ArrayNode diagramNodes = diagram.putArray("nodes");
            ObjectNode source = diagramNodes.addObject();
            source.put("id", "source");
            source.put("type", "DebugCollectionSource");
            source.put("name", "source");
            ObjectNode sink = diagramNodes.addObject();
            sink.put("id", "sink");
            sink.put("type", "DebugCountingSink");
            sink.put("name", "sink");
            diagram.putArray("edges").addObject().put("source", "source").put("target", "sink");

            Map<String, Class<? extends DAGNode<?>>> nodes = new LinkedHashMap<>();
            nodes.put("DebugCollectionSource", DebugCollectionSourceNode.class);
            nodes.put("DebugCountingSink", DebugCountingSinkNode.class);
            FlinkRunner runner = new FlinkRunner(environment, diagram, nodes);
            DAGExecution execution = runner.debug("sink").execute();

            assertEquals(2, CountingSink.count.get());
            assertEquals(true, execution.item("sink").succeed());
        } finally {
            environment.close();
        }
    }

    public static class DebugCollectionSourceNode extends DAGNode<DataStream<JsonNode>> {

        @Override
        public DAGType<DataStream<JsonNode>> outputType() {
            return FlinkTypes.DATASTREAM_JSON;
        }

        @Override
        public boolean configure(JsonNode... configs) {
            return true;
        }

        @Override
        public DataStream<JsonNode> process() {
            ObjectNode first = DPUtil.objectNode().put("message", "hello");
            ObjectNode second = DPUtil.objectNode().put("message", "world");
            return runner(FlinkRunner.class).environment()
                    .fromCollection(Arrays.<JsonNode>asList(first, second), Types.GENERIC(JsonNode.class));
        }
    }

    public static class DebugCountingSinkNode extends DAGSink<Void> {

        @Override
        public DAGType<Void> outputType() {
            return FlinkTypes.VOID;
        }

        @Override
        public boolean configure(JsonNode... configs) {
            return true;
        }

        @Override
        public Void process() {
            input(FlinkTypes.DATASTREAM_JSON).addSink(new CountingSink());
            return null;
        }
    }

    public static class CountingSink implements SinkFunction<JsonNode> {
        static final AtomicInteger count = new AtomicInteger();

        @Override
        public void invoke(JsonNode value, Context context) {
            count.incrementAndGet();
        }
    }
}
