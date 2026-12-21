package com.iisquare.fs.base.dag;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.util.DAGUtil;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DAGUtilTests {

    @Test
    public void formatOptionsTest() {
        JsonNode options = DPUtil.parseJSON("{\"sql\":\"where tenant = '#{tenant}' and id = #{range.id}\"}");
        JsonNode config = DPUtil.parseJSON("{\"tenant\":\"A\",\"range\":{\"id\":2}}");
        JsonNode result = DAGUtil.formatOptions(options, config);
        assertEquals("where tenant = 'A' and id = 2", result.at("/sql").asText());
    }
}
