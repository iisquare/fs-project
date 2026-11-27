package com.iisquare.fs.app.spark.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class JSONStringifyTransformNodeTests {

    @Test
    public void selectedFieldsTest() {
        assertTrue(JSONStringifyTransformNode.selectedFields(null).isEmpty());

        JsonNode array = DPUtil.parseJSON("[\"id\",\" name \",\"\",null]");
        assertEquals(Set.of("id", "name"), JSONStringifyTransformNode.selectedFields(array));

        JsonNode text = DPUtil.parseJSON("\"id, name,status\"");
        assertEquals(Set.of("id", "name", "status"), JSONStringifyTransformNode.selectedFields(text));
    }
}
