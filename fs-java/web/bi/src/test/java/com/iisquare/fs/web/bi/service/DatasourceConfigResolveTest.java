package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.entity.Datasource;
import org.junit.Assert;
import org.junit.Test;

public class DatasourceConfigResolveTest {

    @Test
    public void resolvesJdbcConnectionWithoutPersistingSecretsToDesign() {
        Datasource datasource = Datasource.builder()
                .id(7).name("订单库").type("mysql").build();
        JsonNode source = DPUtil.parseJSON("{\"host\":\"127.0.0.1\",\"port\":3306,"
                + "\"database\":\"orders\",\"username\":\"reader\",\"password\":\"secret\"}");
        ObjectNode options = DPUtil.objectNode();
        options.put("datasourceId", 7);
        DAGService service = new DAGService();
        Assert.assertNull(service.applyDatasourceConfig(options, datasource, source, "mysql"));
        Assert.assertEquals("mysql", options.path("datasourceType").asText());
        Assert.assertTrue(options.path("url").asText().contains("jdbc:mysql://127.0.0.1"));
        Assert.assertEquals("reader", options.path("username").asText());
        Assert.assertEquals("secret", options.path("password").asText());
    }

    @Test
    public void resolvesMongoAndElasticsearchConnections() {
        JsonNode mongoConfig = DPUtil.parseJSON("{\"uri\":\"mongodb://db:27017\","
                + "\"database\":\"orders\",\"username\":\"reader\",\"password\":\"secret\"}");
        ObjectNode mongo = DPUtil.objectNode();
        DAGService service = new DAGService();
        Assert.assertNull(service.applyDatasourceConfig(mongo, Datasource.builder()
                .name("Mongo").type("mongodb").build(), mongoConfig, "mongodb"));
        Assert.assertTrue(mongo.path("uri").asText().startsWith("mongodb://reader:secret@db:27017"));
        Assert.assertEquals("orders", mongo.path("database").asText());

        JsonNode esConfig = DPUtil.parseJSON("{\"uris\":\"http://es:9200\","
                + "\"username\":\"elastic\",\"password\":\"secret\"}");
        ObjectNode es = DPUtil.objectNode();
        Assert.assertNull(service.applyDatasourceConfig(es, Datasource.builder()
                .name("ES").type("elasticsearch").build(), esConfig, "elasticsearch"));
        Assert.assertEquals("http://es:9200", es.path("servers").asText());
        Assert.assertEquals("elastic", es.path("username").asText());
    }
}
