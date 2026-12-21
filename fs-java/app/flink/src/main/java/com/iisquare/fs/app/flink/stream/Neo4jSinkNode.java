package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.app.flink.sink.AbstractBatchSink;
import com.iisquare.fs.app.flink.util.FlinkSinkUtil;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.sink.AbstractNeo4jSink;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.apache.flink.api.connector.sink2.WriterInitContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Neo4j 写入节点，流批统一按批大小和刷新超时通过 $rows 执行 Cypher。
 */
public class Neo4jSinkNode extends AbstractNeo4jSink<Void> {

    private String uri;
    private String username;
    private String password;
    private String database;
    private String cypher;
    private int batchSize;
    private long flushInterval;
    private Set<String> requiredFields;
    private Set<String> allowedFields;

    @Override
    public DAGType<Void> outputType() {
        return FlinkTypes.VOID;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        uri = options.at("/uri").asText("");
        username = options.at("/username").asText("");
        password = options.at("/password").asText("");
        database = options.at("/database").asText("");
        cypher = options.at("/cypher").asText("");
        batchSize = Math.max(1, options.at("/batchSize").asInt(500));
        long configuredInterval = options.at("/flushInterval").asLong(5000L);
        flushInterval = configuredInterval <= 0L
                ? 5000L : Math.min(86400000L, configuredInterval);
        requiredFields = strings(options.get("requiredFields"));
        allowedFields = strings(options.get("allowedFields"));
        return !DPUtil.empty(uri) && !DPUtil.empty(cypher);
    }

    @Override
    public Void process() {
        DataStream<Object> stream = FlinkUtil.union(inputs());
        if (null == stream) return null;
        FlinkSinkUtil.object(stream)
                .sinkTo(new Neo4jSink(uri, username, password, database, cypher,
                        batchSize, flushInterval, requiredFields, allowedFields))
                .name(getClass().getSimpleName())
                .setParallelism(parallelism);
        return null;
    }

    private static Set<String> strings(JsonNode values) {
        Set<String> result = new LinkedHashSet<>();
        if (null == values || !values.isArray()) return result;
        for (JsonNode value : values) {
            String text = value.asText("");
            if (!DPUtil.empty(text)) result.add(text);
        }
        return result;
    }

    private static final class Neo4jSink extends AbstractBatchSink<ObjectNode> {

        private final String uri;
        private final String username;
        private final String password;
        private final String database;
        private final String cypher;
        private final Set<String> requiredFields;
        private final Set<String> allowedFields;

        private Neo4jSink(String uri, String username, String password, String database,
                          String cypher, int batchSize, long flushInterval,
                          Set<String> requiredFields, Set<String> allowedFields) {
            super(batchSize, flushInterval);
            this.uri = uri;
            this.username = username;
            this.password = password;
            this.database = database;
            this.cypher = cypher;
            this.requiredFields = requiredFields;
            this.allowedFields = allowedFields;
        }

        @Override
        protected BatchWriter<ObjectNode> newWriter(
                WriterInitContext context, int batchSize, long flushInterval) {
            return new Neo4jWriter(context, uri, username, password, database, cypher,
                    batchSize, flushInterval, requiredFields, allowedFields);
        }
    }

    private static final class Neo4jWriter extends AbstractBatchSink.BatchWriter<ObjectNode> {

        private final String uri;
        private final String username;
        private final String password;
        private final String database;
        private final String cypher;
        private final Set<String> requiredFields;
        private final Set<String> allowedFields;

        private transient Driver driver;
        private transient SessionConfig sessionConfig;

        private Neo4jWriter(WriterInitContext context, String uri, String username, String password,
                            String database, String cypher, int batchSize, long flushInterval,
                            Set<String> requiredFields, Set<String> allowedFields) {
            super(context, batchSize, flushInterval);
            this.uri = uri;
            this.username = username;
            this.password = password;
            this.database = database;
            this.cypher = cypher;
            this.requiredFields = requiredFields;
            this.allowedFields = allowedFields;
        }

        @Override
        protected void openWriter() {
            Config config = Config.builder()
                    .withMaxConnectionPoolSize(20)
                    .withConnectionTimeout(3000, TimeUnit.MILLISECONDS)
                    .withMaxConnectionLifetime(3600000, TimeUnit.MILLISECONDS)
                    .build();
            driver = GraphDatabase.driver(uri,
                    DPUtil.empty(username) ? AuthTokens.none()
                            : AuthTokens.basic(username, password), config);
            sessionConfig = DPUtil.empty(database)
                    ? SessionConfig.defaultConfig() : SessionConfig.forDatabase(database);
        }

        @Override
        protected void writeBatch(List<ObjectNode> batch) {
            validate(batch.get(0));
            List<Map<String, Object>> rows = new ArrayList<>(batch.size());
            for (ObjectNode value : batch) {
                Map<String, Object> row = new LinkedHashMap<>();
                value.fields().forEachRemaining(entry -> {
                    if (allowedFields.isEmpty() || allowedFields.contains(entry.getKey())) {
                        row.put(entry.getKey(), FlinkSinkUtil.scalar(entry.getValue()));
                    }
                });
                rows.add(row);
            }
            try (Session session = driver.session(sessionConfig)) {
                session.run(cypher, Map.of("rows", rows)).consume();
            }
        }

        @Override
        protected void closeWriter() {
            if (null != driver) driver.close();
        }

        private void validate(ObjectNode value) {
            for (String field : requiredFields) {
                if (!value.has(field)) {
                    throw new IllegalArgumentException("Neo4j写入缺少本体必填字段：" + field);
                }
            }
        }

    }
}
