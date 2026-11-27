package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.app.flink.util.FlinkSinkUtil;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.sink.AbstractNeo4jSink;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Neo4j 写入节点，流批统一按 $rows 缓冲批次执行 Cypher。
 */
public class Neo4jSinkNode extends AbstractNeo4jSink<Void> {

    private String uri;
    private String username;
    private String password;
    private String database;
    private String cypher;
    private int batchSize;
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
        requiredFields = strings(options.get("requiredFields"));
        allowedFields = strings(options.get("allowedFields"));
        return !DPUtil.empty(uri) && !DPUtil.empty(cypher);
    }

    @Override
    public Void process() {
        DataStream<Object> stream = FlinkUtil.union(inputs());
        if (null == stream) return null;
        FlinkSinkUtil.object(stream)
                .addSink(new Neo4jWriter(uri, username, password, database, cypher,
                        batchSize, requiredFields, allowedFields))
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

    private static final class Neo4jWriter extends RichSinkFunction<ObjectNode> {

        private final String uri;
        private final String username;
        private final String password;
        private final String database;
        private final String cypher;
        private final int batchSize;
        private final Set<String> requiredFields;
        private final Set<String> allowedFields;

        private transient Driver driver;
        private transient SessionConfig sessionConfig;
        private transient List<Map<String, Object>> rows;

        private Neo4jWriter(String uri, String username, String password, String database,
                            String cypher, int batchSize, Set<String> requiredFields,
                            Set<String> allowedFields) {
            this.uri = uri;
            this.username = username;
            this.password = password;
            this.database = database;
            this.cypher = cypher;
            this.batchSize = batchSize;
            this.requiredFields = requiredFields;
            this.allowedFields = allowedFields;
        }

        @Override
        public void open(Configuration parameters) {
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
            rows = new ArrayList<>(batchSize);
        }

        @Override
        public void invoke(ObjectNode value, Context context) {
            if (null == value) return;
            if (rows.isEmpty()) validate(value);
            Map<String, Object> row = new LinkedHashMap<>();
            value.fields().forEachRemaining(entry -> {
                if (allowedFields.isEmpty() || allowedFields.contains(entry.getKey())) {
                    row.put(entry.getKey(), FlinkSinkUtil.scalar(entry.getValue()));
                }
            });
            rows.add(row);
            if (rows.size() >= batchSize) flush();
        }

        @Override
        public void close() {
            try {
                if (null != rows && !rows.isEmpty()) flush();
            } finally {
                if (null != driver) driver.close();
            }
        }

        private void validate(ObjectNode value) {
            for (String field : requiredFields) {
                if (!value.has(field)) {
                    throw new IllegalArgumentException("Neo4j写入缺少本体必填字段：" + field);
                }
            }
        }

        private void flush() {
            try (Session session = driver.session(sessionConfig)) {
                session.run(cypher, Map.of("rows", rows)).consume();
            }
            rows.clear();
        }
    }
}
