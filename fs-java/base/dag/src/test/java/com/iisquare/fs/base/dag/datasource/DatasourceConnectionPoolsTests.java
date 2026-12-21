package com.iisquare.fs.base.dag.datasource;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.junit.Assert;
import org.junit.Test;

public class DatasourceConnectionPoolsTests {

    @Test
    public void opensQueriesAndClosesJdbcPool() throws Exception {
        JsonNode config = DPUtil.parseJSON("{\"name\":\"orders\",\"connection\":{"
                + "\"url\":\"jdbc:h2:mem:fs_pool_test;DB_CLOSE_DELAY=-1\","
                + "\"driver\":\"org.h2.Driver\",\"username\":\"sa\",\"password\":\"\"},"
                + "\"pool\":{\"maximumPoolSize\":3,\"minimumIdle\":1,"
                + "\"connectionTimeoutMs\":5000,\"validationTimeoutMs\":2000,"
                + "\"idleTimeoutMs\":120000,\"maxLifetimeMs\":240000,"
                + "\"keepaliveTimeMs\":60000}}");
        try (DatasourceConnectionPools.JdbcPool pool =
                     DatasourceConnectionPools.jdbc(config)) {
            Assert.assertEquals(3, pool.dataSource().getMaximumPoolSize());
            Integer value = pool.execute(connection -> {
                try (var statement = connection.createStatement();
                     var result = statement.executeQuery("SELECT 1")) {
                    result.next();
                    return result.getInt(1);
                }
            });
            Assert.assertEquals(Integer.valueOf(1), value);
            Assert.assertTrue(pool.dataSource().isRunning());
        }
    }

    @Test
    public void constructsAndClosesOfficialServiceClients() throws Exception {
        try (DatasourceConnectionPools.MongoPool mongo =
                     DatasourceConnectionPools.mongo(DPUtil.parseJSON(
                             "{\"connection\":{\"uri\":\"mongodb://127.0.0.1:27017/test\"},"
                                     + "\"pool\":{\"maximumPoolSize\":2,\"minimumIdle\":1,"
                                     + "\"connectionTimeoutMs\":1000}}"));
             DatasourceConnectionPools.ElasticsearchPool elasticsearch =
                     DatasourceConnectionPools.elasticsearch(DPUtil.parseJSON(
                             "{\"connection\":{\"servers\":\"http://127.0.0.1:9200\"},"
                                     + "\"pool\":{\"maximumPoolSize\":2,"
                                     + "\"connectionTimeoutMs\":1000}}"));
             DatasourceConnectionPools.Neo4jPool neo4j =
                     DatasourceConnectionPools.neo4j(DPUtil.parseJSON(
                             "{\"connection\":{\"uri\":\"neo4j://127.0.0.1:7687\"},"
                                     + "\"pool\":{\"maximumPoolSize\":2,"
                                     + "\"connectionTimeoutMs\":1000}}"))) {
            Assert.assertNotNull(mongo.client());
            Assert.assertNotNull(elasticsearch.client());
            Assert.assertNotNull(neo4j.driver());
        }
    }

    @Test
    public void rejectsMissingConnectionFieldsBeforeCreatingClients() {
        Assert.assertThrows(IllegalArgumentException.class,
                () -> DatasourceConnectionPools.jdbc(DPUtil.parseJSON("{}")));
        Assert.assertThrows(IllegalArgumentException.class,
                () -> DatasourceConnectionPools.mongo(DPUtil.parseJSON(
                        "{\"connection\":{}}")));
        Assert.assertThrows(IllegalArgumentException.class,
                () -> DatasourceConnectionPools.elasticsearch(DPUtil.parseJSON(
                        "{\"connection\":{}}")));
    }

    @Test
    public void selectsDatasourceByConfigurationNodeName() {
        JsonNode business = DPUtil.parseJSON("{\"batchSize\":200}");
        JsonNode orders = DPUtil.parseJSON("{\"kind\":\"datasource\","
                + "\"configNodeName\":\"订单库连接\",\"name\":\"orders\","
                + "\"type\":\"mysql\",\"connection\":{\"url\":\"jdbc:mysql://orders\"}}");
        JsonNode customer = DPUtil.parseJSON("{\"kind\":\"datasource\","
                + "\"configNodeName\":\"维表数据库\",\"name\":\"customer\","
                + "\"type\":\"mysql\",\"connection\":{\"url\":\"jdbc:mysql://customer\"}}");
        JsonNode selected = DatasourceConnectionPools.findDatasource(
                new JsonNode[]{business, orders, customer}, "维表数据库");
        Assert.assertEquals("jdbc:mysql://customer",
                selected.at("/connection/url").asText());
        Assert.assertEquals("jdbc:mysql://orders",
                DatasourceConnectionPools.findDatasource(
                        new JsonNode[]{business, orders, customer}, "").at("/connection/url").asText());
        IllegalArgumentException error = Assert.assertThrows(
                IllegalArgumentException.class,
                () -> DatasourceConnectionPools.findDatasource(
                        new JsonNode[]{business, orders}, "不存在"));
        Assert.assertTrue(error.getMessage().contains("订单库连接"));
    }
}
