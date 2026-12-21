package com.iisquare.fs.app.flink.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.util.DAGHttpUtil;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.java.typeutils.RowTypeInfo;
import org.apache.flink.types.Row;
import org.junit.Assert;
import org.junit.Test;

import java.util.List;

public class HttpSourceNodeTests {

    @Test
    public void infersRowsAndConvertsConflictingFieldsToString() {
        JsonNode data = DPUtil.parseJSON("["
                + "{\"id\":1,\"score\":1.5,\"name\":\"a\",\"nested\":{\"x\":1},\"mixed\":1},"
                + "{\"id\":2,\"score\":2,\"name\":\"b\",\"nested\":{\"y\":2},\"mixed\":\"2\"}"
                + "]");
        List<JsonNode> records = DAGHttpUtil.records(data);
        HttpSourceNode.Schema schema = HttpSourceNode.schema(records);
        RowTypeInfo type = schema.type();

        Assert.assertArrayEquals(
                new String[]{"id", "score", "name", "nested", "mixed"},
                type.getFieldNames());
        Assert.assertEquals(Types.LONG, type.getTypeAt(0));
        Assert.assertEquals(Types.DOUBLE, type.getTypeAt(1));
        Assert.assertEquals(Types.STRING, type.getTypeAt(2));
        Assert.assertEquals(Types.STRING, type.getTypeAt(4));

        Row first = schema.row(records.get(0));
        Row second = schema.row(records.get(1));
        Assert.assertEquals(1L, first.getField(0));
        Assert.assertEquals("1", first.getField(4));
        Assert.assertEquals("2", second.getField(4));
        Assert.assertNotNull(first.getField(3));
    }

    @Test
    public void exposesValueFieldForScalarRecords() {
        List<JsonNode> records = DAGHttpUtil.records(DPUtil.parseJSON("\"hello\""));
        HttpSourceNode.Schema schema = HttpSourceNode.schema(records);
        Assert.assertArrayEquals(new String[]{"value"}, schema.type().getFieldNames());
        Assert.assertEquals("hello", schema.row(records.get(0)).getField(0));
    }
}
