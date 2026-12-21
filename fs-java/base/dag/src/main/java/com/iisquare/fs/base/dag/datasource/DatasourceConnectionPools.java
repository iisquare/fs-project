package com.iisquare.fs.base.dag.datasource;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.http.HttpHost;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.elasticsearch.client.RestClient;
import org.elasticsearch.client.RestClientBuilder;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 外部 JAR 节点可直接复用的数据源客户端工厂。
 *
 * 所有工厂都接收 DatasourceConfigNode 输出的标准配置，且必须在算子 open/分区开始时
 * 调用、在 close/分区结束时关闭。连接池实例不可序列化，禁止作为 DAGNode 字段提前创建。
 */
public final class DatasourceConnectionPools {

    private DatasourceConnectionPools() {
    }

    /**
     * 按编排节点名称查找数据源配置；名称留空时取第一个数据源配置。
     */
    public static JsonNode findDatasource(JsonNode[] configs, String configNodeName) {
        String expected = null == configNodeName ? "" : configNodeName.trim();
        List<String> available = new ArrayList<>();
        JsonNode first = null;
        if (null != configs) {
            for (JsonNode config : configs) {
                if (null == config || !"datasource".equals(config.path("kind").asText(""))) continue;
                String nodeName = config.path("configNodeName").asText("");
                String label = nodeName.isBlank() ? config.path("name").asText("未命名数据源") : nodeName;
                available.add(label);
                if (null == first) first = config;
                if (expected.isBlank() || expected.equals(nodeName)) return config;
            }
        }
        if (available.isEmpty()) {
            throw new IllegalArgumentException("未找到数据源配置，请先把“数据源配置”节点连接到当前 JAR 节点");
        }
        throw new IllegalArgumentException("未找到名称为“" + expected
                + "”的数据源配置节点，可用节点：" + String.join("、", available));
    }

    public static JsonNode findDatasource(JsonNode... configs) {
        return findDatasource(configs, "");
    }

    public static JdbcPool jdbc(JsonNode[] configs, String configNodeName) {
        return jdbc(findDatasource(configs, configNodeName));
    }

    public static JdbcPool jdbc(JsonNode[] configs) {
        return jdbc(findDatasource(configs, ""));
    }

    public static JdbcPool jdbc(JsonNode config) {
        JsonNode connection = requiredObject(config, "connection");
        JsonNode pool = optionalObject(config.get("pool"));
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(requiredText(connection, "url"));
        String driver = connection.path("driver").asText("");
        if (!driver.isBlank()) hikari.setDriverClassName(driver);
        hikari.setUsername(connection.path("username").asText(""));
        hikari.setPassword(connection.path("password").asText(""));
        hikari.setPoolName(poolName(config));
        hikari.setMaximumPoolSize(positive(pool, "maximumPoolSize", 4));
        hikari.setMinimumIdle((int) Math.min(hikari.getMaximumPoolSize(),
                nonNegative(pool, "minimumIdle", 1)));
        long connectionTimeout = positive(pool, "connectionTimeoutMs", 5000L);
        hikari.setConnectionTimeout(Math.max(250L, connectionTimeout));
        hikari.setValidationTimeout(Math.min(hikari.getConnectionTimeout(),
                Math.max(250L, positive(pool, "validationTimeoutMs", 2000L))));
        long idle = nonNegative(pool, "idleTimeoutMs", 120000L);
        long lifetime = nonNegative(pool, "maxLifetimeMs", 240000L);
        if (lifetime > 0L && lifetime < 30000L) lifetime = 30000L;
        if (idle > 0L && lifetime > 0L && idle >= lifetime) idle = lifetime - 1000L;
        hikari.setIdleTimeout(idle);
        hikari.setMaxLifetime(lifetime);
        long keepalive = nonNegative(pool, "keepaliveTimeMs", 60000L);
        if (keepalive > 0L) {
            if (lifetime > 0L && keepalive >= lifetime) keepalive = lifetime - 1000L;
            if (keepalive >= 30000L) hikari.setKeepaliveTime(keepalive);
        }
        long leak = nonNegative(pool, "leakDetectionThresholdMs", 0L);
        if (leak > 0L) hikari.setLeakDetectionThreshold(leak);
        return new JdbcPool(new HikariDataSource(hikari));
    }

    public static MongoPool mongo(JsonNode config) {
        JsonNode connection = requiredObject(config, "connection");
        JsonNode pool = optionalObject(config.get("pool"));
        MongoClientSettings.Builder settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(requiredText(connection, "uri")));
        int maximum = positive(pool, "maximumPoolSize", 20);
        settings.applyToConnectionPoolSettings(builder -> {
            builder.maxSize(maximum)
                    .minSize((int) Math.min(maximum,
                            nonNegative(pool, "minimumIdle", 1)))
                    .maxWaitTime(positive(pool, "connectionTimeoutMs", 5000L),
                            TimeUnit.MILLISECONDS);
            long idle = nonNegative(pool, "idleTimeoutMs", 600000L);
            if (idle > 0L) builder.maxConnectionIdleTime(idle, TimeUnit.MILLISECONDS);
            long lifetime = nonNegative(pool, "maxLifetimeMs", 0L);
            if (lifetime > 0L) builder.maxConnectionLifeTime(lifetime, TimeUnit.MILLISECONDS);
        });
        return new MongoPool(MongoClients.create(settings.build()));
    }

    public static MongoPool mongo(JsonNode[] configs, String configNodeName) {
        return mongo(findDatasource(configs, configNodeName));
    }

    public static MongoPool mongo(JsonNode[] configs) {
        return mongo(findDatasource(configs, ""));
    }

    public static ElasticsearchPool elasticsearch(JsonNode config) {
        JsonNode connection = requiredObject(config, "connection");
        JsonNode pool = optionalObject(config.get("pool"));
        String targets = connection.path("servers").asText("");
        if (targets.isBlank()) targets = connection.path("uris").asText("");
        if (targets.isBlank()) throw new IllegalArgumentException("数据源配置缺少 Elasticsearch 服务地址");
        List<HttpHost> hosts = new ArrayList<>();
        for (String item : DPUtil.explode(",", targets)) {
            if (!item.isBlank()) hosts.add(HttpHost.create(item.trim()));
        }
        if (hosts.isEmpty()) throw new IllegalArgumentException("数据源配置缺少 Elasticsearch 服务地址");
        int maximum = positive(pool, "maximumPoolSize", 20);
        int connectTimeout = positive(pool, "connectionTimeoutMs", 5000);
        String username = connection.path("username").asText("");
        String password = connection.path("password").asText("");
        RestClientBuilder builder = RestClient.builder(hosts.toArray(new HttpHost[0]))
                .setRequestConfigCallback(request -> request
                        .setConnectTimeout(connectTimeout)
                        .setSocketTimeout(connectTimeout)
                        .setConnectionRequestTimeout(connectTimeout))
                .setHttpClientConfigCallback(client -> {
                    client.setMaxConnTotal(maximum).setMaxConnPerRoute(maximum);
                    if (!username.isBlank()) {
                        CredentialsProvider credentials = new BasicCredentialsProvider();
                        credentials.setCredentials(AuthScope.ANY,
                                new UsernamePasswordCredentials(username, password));
                        client.setDefaultCredentialsProvider(credentials);
                    }
                    return client;
                });
        return new ElasticsearchPool(builder.build());
    }

    public static ElasticsearchPool elasticsearch(JsonNode[] configs, String configNodeName) {
        return elasticsearch(findDatasource(configs, configNodeName));
    }

    public static ElasticsearchPool elasticsearch(JsonNode[] configs) {
        return elasticsearch(findDatasource(configs, ""));
    }

    public static Neo4jPool neo4j(JsonNode config) {
        JsonNode connection = requiredObject(config, "connection");
        JsonNode pool = optionalObject(config.get("pool"));
        Config.ConfigBuilder builder = Config.builder()
                .withMaxConnectionPoolSize(positive(pool, "maximumPoolSize", 20))
                .withConnectionTimeout(positive(pool, "connectionTimeoutMs", 5000L),
                        TimeUnit.MILLISECONDS)
                .withConnectionAcquisitionTimeout(positive(pool, "connectionTimeoutMs", 5000L),
                        TimeUnit.MILLISECONDS);
        long lifetime = nonNegative(pool, "maxLifetimeMs", 0L);
        if (lifetime > 0L) builder.withMaxConnectionLifetime(lifetime, TimeUnit.MILLISECONDS);
        String uri = requiredText(connection, "uri");
        String username = connection.path("username").asText("");
        String password = connection.path("password").asText("");
        Driver driver = username.isBlank()
                ? GraphDatabase.driver(uri, builder.build())
                : GraphDatabase.driver(uri, AuthTokens.basic(username, password), builder.build());
        return new Neo4jPool(driver);
    }

    public static Neo4jPool neo4j(JsonNode[] configs, String configNodeName) {
        return neo4j(findDatasource(configs, configNodeName));
    }

    public static Neo4jPool neo4j(JsonNode[] configs) {
        return neo4j(findDatasource(configs, ""));
    }

    private static JsonNode requiredObject(JsonNode config, String field) {
        JsonNode value = config == null ? null : config.get(field);
        if (null == value || !value.isObject()) {
            throw new IllegalArgumentException("数据源配置缺少 " + field + " 对象");
        }
        return value;
    }

    private static JsonNode optionalObject(JsonNode value) {
        return null != value && value.isObject() ? value : DPUtil.objectNode();
    }

    private static String requiredText(JsonNode config, String field) {
        String value = config.path(field).asText("").trim();
        if (value.isBlank()) throw new IllegalArgumentException("数据源配置缺少 " + field);
        return value;
    }

    private static int positive(JsonNode config, String field, int fallback) {
        int value = config.path(field).asInt(fallback);
        return value > 0 ? value : fallback;
    }

    private static long positive(JsonNode config, String field, long fallback) {
        long value = config.path(field).asLong(fallback);
        return value > 0L ? value : fallback;
    }

    private static long nonNegative(JsonNode config, String field, long fallback) {
        long value = config.path(field).asLong(fallback);
        return Math.max(0L, value);
    }

    private static String poolName(JsonNode config) {
        String name = config.path("name").asText("").trim()
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        return "fs-" + (name.isBlank() ? "datasource" : name);
    }

    @FunctionalInterface
    public interface JdbcWork<T> {
        T execute(Connection connection) throws Exception;
    }

    public static final class JdbcPool implements AutoCloseable {
        private final HikariDataSource dataSource;

        private JdbcPool(HikariDataSource dataSource) {
            this.dataSource = dataSource;
        }

        public HikariDataSource dataSource() {
            return dataSource;
        }

        public Connection getConnection() throws SQLException {
            return dataSource.getConnection();
        }

        public <T> T execute(JdbcWork<T> work) throws Exception {
            try (Connection connection = getConnection()) {
                return work.execute(connection);
            }
        }

        @Override
        public void close() {
            dataSource.close();
        }
    }

    public static final class MongoPool implements AutoCloseable {
        private final MongoClient client;

        private MongoPool(MongoClient client) {
            this.client = client;
        }

        public MongoClient client() {
            return client;
        }

        @Override
        public void close() {
            client.close();
        }
    }

    public static final class ElasticsearchPool implements AutoCloseable {
        private final RestClient client;

        private ElasticsearchPool(RestClient client) {
            this.client = client;
        }

        public RestClient client() {
            return client;
        }

        @Override
        public void close() throws Exception {
            client.close();
        }
    }

    public static final class Neo4jPool implements AutoCloseable {
        private final Driver driver;

        private Neo4jPool(Driver driver) {
            this.driver = driver;
        }

        public Driver driver() {
            return driver;
        }

        @Override
        public void close() {
            driver.close();
        }
    }
}
