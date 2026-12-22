package com.iisquare.fs.base.dag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.util.DAGUtil;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DAGUtilTests {

    @Test
    public void formatOptionsTest() {
        JsonNode options = DPUtil.parseJSON("{\"sql\":\"where tenant = '#{tenant}' and id = #{range.id}\"}");
        JsonNode config = DPUtil.parseJSON("{\"tenant\":\"A\",\"range\":{\"id\":2}}");
        JsonNode result = DAGUtil.formatOptions(options, config);
        assertEquals("where tenant = 'A' and id = 2", result.at("/sql").asText());
    }

    @Test
    public void loadExportFileTest() throws Exception {
        ObjectNode snapshot = DPUtil.objectNode();
        snapshot.put("format", "fs-bi-diagram").put("version", 1);
        snapshot.put("name", "本地调试").put("engine", "flink").put("model", "stream");
        snapshot.put("resourceAmount", 3).put("checkpointEnabled", 1);
        snapshot.put("checkpointMode", "AT_LEAST_ONCE").put("checkpointPath", "file:///data/checkpoint");
        snapshot.put("checkpointInterval", 15000).put("checkpointMinPause", 2000);
        ObjectNode content = snapshot.putObject("content");
        ArrayNode cells = content.putArray("cells");
        ObjectNode source = cells.addObject().put("id", "source-1").put("shape", "flow-node");
        ObjectNode sourceData = source.putObject("data");
        sourceData.put("type", "JDBCSource").put("name", "读取订单").put("parallelism", 2);
        sourceData.put("kvConfigPrefix", "order");
        sourceData.putObject("options").put("sql", "select * from orders");
        ObjectNode sink = cells.addObject().put("id", "sink-1").put("shape", "flow-node");
        ObjectNode sinkData = sink.putObject("data");
        sinkData.put("type", "JDBCSink").put("name", "写入结果").put("parallelism", 1);
        ObjectNode edge = cells.addObject().put("id", "edge-1").put("shape", "flow-edge");
        edge.putObject("source").put("cell", "source-1");
        edge.putObject("target").put("cell", "sink-1");
        cells.addObject().put("id", "group-1").put("shape", "flow-group")
                .putObject("data").put("type", "GroupLayout");

        Path file = Files.createTempFile("fs-bi-diagram-", ".json");
        try {
            Files.writeString(file, DPUtil.stringify(snapshot), StandardCharsets.UTF_8);
            JsonNode diagram = DAGUtil.loadDiagram(file.toUri().toString());
            assertEquals("本地调试", diagram.at("/name").asText());
            assertEquals("flink", diagram.at("/engine").asText());
            assertEquals("stream", diagram.at("/model").asText());
            assertEquals(3, diagram.at("/resourceAmount").asInt());
            assertEquals(2, diagram.at("/nodes").size());
            assertEquals("source-1", diagram.at("/nodes/0/id").asText());
            assertEquals("order", diagram.at("/nodes/0/kvConfigPrefix").asText());
            assertEquals("select * from orders", diagram.at("/nodes/0/options/sql").asText());
            assertEquals(1, diagram.at("/edges").size());
            assertEquals("source-1", diagram.at("/edges/0/source").asText());
            assertEquals("sink-1", diagram.at("/edges/0/target").asText());
            assertTrue(diagram.at("/checkpoint/enabled").asBoolean());
            assertEquals("AT_LEAST_ONCE", diagram.at("/checkpoint/mode").asText());
            assertEquals(15000, diagram.at("/checkpoint/interval").asInt());
            assertEquals(1, diagram.at("/checkpoint/maxConcurrent").asInt());
            assertEquals("file:///data/checkpoint", diagram.at("/checkpoint/path").asText());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    public void loadExportRequiresCurrentFormatAndContentTest() throws Exception {
        Path file = Files.createTempFile("fs-bi-diagram-", ".json");
        try {
            Files.writeString(file, "{\"format\":\"legacy\",\"version\":1}",
                    StandardCharsets.UTF_8);
            try {
                DAGUtil.loadDiagram(file.toUri().toString());
                fail("应拒绝非导出格式");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage().contains("格式不受支持"));
            }

            Files.writeString(file,
                    "{\"format\":\"fs-bi-diagram\",\"version\":1,\"content\":{}}",
                    StandardCharsets.UTF_8);
            try {
                DAGUtil.loadDiagram(file.toUri().toString());
                fail("应拒绝缺少画布的导出文件");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage().contains("content.cells"));
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
