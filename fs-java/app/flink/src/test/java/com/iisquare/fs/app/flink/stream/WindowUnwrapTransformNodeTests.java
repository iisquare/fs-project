package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.junit.Assert;
import org.junit.Test;

import java.util.List;

public class WindowUnwrapTransformNodeTests {

    @Test
    public void unwrapsItemsAndPreservesOriginalFields() {
        List<ObjectNode> rows = WindowUnwrapTransformNode.unwrap(
                DPUtil.parseJSON("{\"windowKey\":\"tenant-a\",\"count\":2,"
                        + "\"items\":[{\"after\":{\"id\":1}},{\"after\":{\"id\":2}}]}"),
                false, "__window_");
        Assert.assertEquals(2, rows.size());
        Assert.assertEquals(1, rows.get(0).at("/after/id").asInt());
        Assert.assertEquals(2, rows.get(1).at("/after/id").asInt());
        Assert.assertFalse(rows.get(0).has("items"));
    }

    @Test
    public void optionallyCopiesMetadataWithoutOverwritingBusinessFields() {
        List<ObjectNode> rows = WindowUnwrapTransformNode.unwrap(
                DPUtil.parseJSON("{\"windowStart\":\"t1\",\"windowEnd\":\"t2\","
                        + "\"windowKey\":\"A\",\"count\":1,"
                        + "\"items\":[{\"id\":1,\"__window_windowKey\":\"mine\"}]}"),
                true, "__window_");
        ObjectNode row = rows.get(0);
        Assert.assertEquals("t1", row.path("__window_windowStart").asText());
        Assert.assertEquals(1, row.path("__window_count").asInt());
        Assert.assertEquals("mine", row.path("__window_windowKey").asText());
    }

    @Test
    public void wrapsScalarItemsAndSkipsEmptyWindows() {
        List<ObjectNode> rows = WindowUnwrapTransformNode.unwrap(
                DPUtil.parseJSON("{\"items\":[\"a\",2]}"), false, "__window_");
        Assert.assertEquals("a", rows.get(0).path("value").asText());
        Assert.assertEquals(2, rows.get(1).path("value").asInt());
        Assert.assertTrue(WindowUnwrapTransformNode.unwrap(
                DPUtil.parseJSON("{\"items\":[]}"), false, "__window_").isEmpty());
    }

    @Test
    public void rejectsDataThatIsNotAWindowEnvelope() {
        IllegalArgumentException missing = Assert.assertThrows(
                IllegalArgumentException.class,
                () -> WindowUnwrapTransformNode.unwrap(
                        DPUtil.parseJSON("{\"after\":{\"id\":1}}"), false, "__window_"));
        Assert.assertTrue(missing.getMessage().contains("items"));
        Assert.assertThrows(
                IllegalArgumentException.class,
                () -> WindowUnwrapTransformNode.unwrap(
                        DPUtil.parseJSON("\"plain\""), false, "__window_"));
    }
}
