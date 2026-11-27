package com.iisquare.fs.web.bi.datasource;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.junit.Assert;
import org.junit.Test;

public class DamengConnectorTest {

    @Test
    public void buildsSchemaAwareJdbcUrl() {
        ObjectNode config = DPUtil.objectNode();
        config.put("host", "127.0.0.1");
        config.put("port", 5236);
        config.put("username", "SYSDBA");
        config.put("password", "change-me");
        config.put("paramsQueryString", "connectTimeout=5000");

        DamengConnector connector = new DamengConnector("dameng", config);

        Assert.assertEquals("dm", connector.protocol());
        Assert.assertEquals(DamengConnector.DRIVER_CLASS, connector.driverClassName());
        Assert.assertEquals(
                "jdbc:dm://127.0.0.1:5236?connectTimeout=5000&schema=APP",
                connector.url("APP"));
        Assert.assertEquals(
                "jdbc:dm://127.0.0.1:5236?connectTimeout=5000",
                connector.url(""));
    }
}
