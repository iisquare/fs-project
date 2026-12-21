package com.iisquare.fs.base.dag.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.junit.Assert;
import org.junit.Test;

public class DatasourceConfigNodeTests {

    @Test
    public void outputsStableJdbcDatasourceContract() {
        DatasourceConfigNode node = new DatasourceConfigNode();
        node.setId("node-db");
        node.setName("维表数据库");
        node.setOptions(DPUtil.parseJSON("{\"datasourceId\":7,"
                + "\"datasourceName\":\"订单库\",\"datasourceType\":\"mysql\","
                + "\"url\":\"jdbc:mysql://db/orders\",\"driver\":\"com.mysql.cj.jdbc.Driver\","
                + "\"username\":\"reader\",\"password\":\"secret\","
                + "\"maximumPoolSize\":6,\"keepaliveTimeMs\":45000}"));
        JsonNode result = node.process();
        Assert.assertEquals("datasource", result.path("kind").asText());
        Assert.assertEquals("node-db", result.path("configNodeId").asText());
        Assert.assertEquals("维表数据库", result.path("configNodeName").asText());
        Assert.assertEquals("mysql", result.path("type").asText());
        Assert.assertEquals("jdbc:mysql://db/orders",
                result.at("/connection/url").asText());
        Assert.assertEquals("secret", result.at("/connection/password").asText());
        Assert.assertEquals(6, result.at("/pool/maximumPoolSize").asInt());
        Assert.assertEquals(45000L, result.at("/pool/keepaliveTimeMs").asLong());
        Assert.assertEquals(5000L, result.at("/pool/connectionTimeoutMs").asLong());
    }

    @Test
    public void outputsMongoAndElasticsearchConnections() {
        DatasourceConfigNode mongo = new DatasourceConfigNode();
        mongo.setOptions(DPUtil.parseJSON("{\"datasourceType\":\"mongodb\","
                + "\"uri\":\"mongodb://user:pass@host:27017/db\",\"database\":\"db\"}"));
        JsonNode mongoResult = mongo.process();
        Assert.assertEquals("mongodb", mongoResult.path("type").asText());
        Assert.assertEquals("mongodb://user:pass@host:27017/db",
                mongoResult.at("/connection/uri").asText());
        Assert.assertEquals(600000L, mongoResult.at("/pool/idleTimeoutMs").asLong());

        DatasourceConfigNode elasticsearch = new DatasourceConfigNode();
        elasticsearch.setOptions(DPUtil.parseJSON("{\"datasourceType\":\"elasticsearch\","
                + "\"servers\":\"http://es:9200\",\"username\":\"elastic\",\"password\":\"pass\","
                + "\"maximumPoolSize\":12}"));
        JsonNode esResult = elasticsearch.process();
        Assert.assertEquals("elasticsearch", esResult.path("type").asText());
        Assert.assertEquals("http://es:9200", esResult.at("/connection/servers").asText());
        Assert.assertEquals(12, esResult.at("/pool/maximumPoolSize").asInt());
        Assert.assertEquals(0L, esResult.at("/pool/keepaliveTimeMs").asLong());
    }
}
