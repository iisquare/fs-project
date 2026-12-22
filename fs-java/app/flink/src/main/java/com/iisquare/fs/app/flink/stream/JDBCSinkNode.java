package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.app.flink.sink.AbstractBatchSink;
import com.iisquare.fs.app.flink.util.FlinkSinkUtil;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.DAGCore;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.sink.AbstractJDBCSink;
import org.apache.flink.api.connector.sink2.WriterInitContext;
import org.apache.flink.streaming.api.datastream.DataStream;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 关系型数据库写入节点，流批统一按批大小和刷新超时提交。
 */
public class JDBCSinkNode extends AbstractJDBCSink<Void> {

    private String url;
    private String username;
    private String password;
    private String driver;
    private String table;
    private String mode;
    private List<String> keyFields;
    private Set<String> excludeUpdates;
    private int batchSize;
    private long flushInterval;
    private boolean transaction;

    @Override
    public DAGType<Void> outputType() {
        return FlinkTypes.VOID;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        url = options.at("/url").asText("");
        username = options.at("/username").asText("");
        password = options.at("/password").asText("");
        driver = DAGCore.jdbcDriver(options.at("/driver").asText(""));
        table = options.at("/table").asText("");
        mode = options.at("/mode").asText("append").toLowerCase(Locale.ROOT);
        keyFields = fields(options.at("/keyFields").asText(""));
        excludeUpdates = new LinkedHashSet<>(fields(options.at("/updateExclude").asText("")));
        batchSize = Math.max(1, options.at("/batchSize").asInt(500));
        long configuredInterval = options.at("/flushInterval").asLong(5000L);
        flushInterval = configuredInterval <= 0L
                ? 5000L : Math.min(86400000L, configuredInterval);
        transaction = options.at("/transaction").asBoolean(false);
        return !DPUtil.empty(url) && table.matches("[A-Za-z0-9_.]+")
                && Arrays.asList("append", "overwrite", "upsert").contains(mode);
    }

    @Override
    public Void process() {
        DataStream<Object> stream = FlinkUtil.union(inputs());
        if (null == stream) return null;
        FlinkSinkUtil.object(stream)
                .sinkTo(new JdbcSink(url, username, password, driver, table, mode,
                        keyFields, excludeUpdates, batchSize, flushInterval, transaction))
                .name(getClass().getSimpleName())
                .setParallelism("overwrite".equals(mode) ? 1 : parallelism);
        return null;
    }

    private static List<String> fields(String value) {
        if (DPUtil.empty(value)) return Collections.emptyList();
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .toList();
    }

    private static final class JdbcSink extends AbstractBatchSink<ObjectNode> {

        private final String url;
        private final String username;
        private final String password;
        private final String driver;
        private final String table;
        private final String mode;
        private final List<String> keys;
        private final Set<String> excludeUpdates;
        private final boolean transaction;

        private JdbcSink(String url, String username, String password, String driver,
                         String table, String mode, List<String> keys,
                         Set<String> excludeUpdates, int batchSize, long flushInterval,
                         boolean transaction) {
            super(batchSize, flushInterval);
            this.url = url;
            this.username = username;
            this.password = password;
            this.driver = driver;
            this.table = table;
            this.mode = mode;
            this.keys = keys;
            this.excludeUpdates = excludeUpdates;
            this.transaction = transaction;
        }

        @Override
        protected BatchWriter<ObjectNode> newWriter(
                WriterInitContext context, int batchSize, long flushInterval) {
            return new JdbcWriter(context, url, username, password, driver, table, mode,
                    keys, excludeUpdates, batchSize, flushInterval, transaction);
        }
    }

    private static final class JdbcWriter extends AbstractBatchSink.BatchWriter<ObjectNode> {

        private final String url;
        private final String username;
        private final String password;
        private final String driver;
        private final String table;
        private final String mode;
        private final List<String> keys;
        private final Set<String> excludeUpdates;
        private final boolean transaction;

        private transient Connection connection;
        private transient List<String> columns;

        private JdbcWriter(WriterInitContext context, String url, String username, String password,
                           String driver, String table, String mode, List<String> keys,
                           Set<String> excludeUpdates, int batchSize, long flushInterval,
                           boolean transaction) {
            super(context, batchSize, flushInterval);
            this.url = url;
            this.username = username;
            this.password = password;
            this.driver = driver;
            this.table = table;
            this.mode = mode;
            this.keys = keys;
            this.excludeUpdates = excludeUpdates;
            this.transaction = transaction;
        }

        @Override
        protected void openWriter() throws Exception {
            if (!DPUtil.empty(driver)) Class.forName(driver);
            connection = DriverManager.getConnection(url, username, password);
            connection.setAutoCommit(!transaction);
            if ("overwrite".equals(mode)) {
                try (java.sql.Statement statement = connection.createStatement()) {
                    statement.execute("DELETE FROM " + quotedTable());
                }
                if (transaction) connection.commit();
            }
        }

        @Override
        protected void writeBatch(List<ObjectNode> batch) throws Exception {
            if (null == columns) {
                columns = new ArrayList<>();
                batch.get(0).fieldNames().forEachRemaining(columns::add);
                validateColumns();
            }
            try (PreparedStatement statement = connection.prepareStatement(statementSql())) {
                for (ObjectNode value : batch) {
                    for (int index = 0; index < columns.size(); index++) {
                        statement.setObject(index + 1,
                                FlinkSinkUtil.scalar(value.get(columns.get(index))));
                    }
                    statement.addBatch();
                }
                statement.executeBatch();
                if (transaction) connection.commit();
            } catch (Exception e) {
                if (transaction) connection.rollback();
                throw e;
            }
        }

        @Override
        protected void closeWriter() throws Exception {
            if (null != connection) connection.close();
        }

        private void validateColumns() {
            for (String column : columns) {
                if (!column.matches("[A-Za-z0-9_]+")) {
                    throw new IllegalArgumentException("非法字段名：" + column);
                }
            }
            if ("upsert".equals(mode)) {
                List<String> effective = effectiveKeys();
                for (String key : effective) {
                    if (!columns.contains(key)) {
                        throw new IllegalArgumentException("upsert 主键字段不存在：" + key);
                    }
                }
            }
        }

        private String statementSql() {
            String quote = quote();
            String columnList = columns.stream().map(column -> quote + column + quote)
                    .collect(Collectors.joining(","));
            String placeholders = String.join(",",
                    Collections.nCopies(columns.size(), "?"));
            String insert = "INSERT INTO " + quotedTable() + " (" + columnList + ") VALUES ("
                    + placeholders + ")";
            if (!"upsert".equals(mode)) return insert;
            List<String> effectiveKeys = effectiveKeys();
            if (url.startsWith("jdbc:postgresql:")) {
                String keysText = effectiveKeys.stream().map(key -> quote + key + quote)
                        .collect(Collectors.joining(","));
                String updates = columns.stream()
                        .filter(column -> !effectiveKeys.contains(column)
                                && !excludeUpdates.contains(column))
                        .map(column -> quote + column + quote + "=EXCLUDED."
                                + quote + column + quote)
                        .collect(Collectors.joining(","));
                return insert + " ON CONFLICT (" + keysText + ") "
                        + (DPUtil.empty(updates) ? "DO NOTHING" : "DO UPDATE SET " + updates);
            }
            if (url.startsWith("jdbc:dm:")) {
                String aliases = columns.stream()
                        .map(column -> "? AS " + quote + column + quote)
                        .collect(Collectors.joining(","));
                String conditions = effectiveKeys.stream()
                        .map(key -> "t." + quote + key + quote + "=s." + quote + key + quote)
                        .collect(Collectors.joining(" AND "));
                String updates = columns.stream()
                        .filter(column -> !effectiveKeys.contains(column)
                                && !excludeUpdates.contains(column))
                        .map(column -> "t." + quote + column + quote + "=s."
                                + quote + column + quote)
                        .collect(Collectors.joining(","));
                String source = "SELECT " + aliases + " FROM DUAL";
                StringBuilder sql = new StringBuilder("MERGE INTO ").append(quotedTable())
                        .append(" t USING (").append(source).append(") s ON (").append(conditions)
                        .append(")");
                if (!DPUtil.empty(updates)) sql.append(" WHEN MATCHED THEN UPDATE SET ").append(updates);
                sql.append(" WHEN NOT MATCHED THEN INSERT (").append(columnList)
                        .append(") VALUES (")
                        .append(columns.stream().map(column -> "s." + quote + column + quote)
                                .collect(Collectors.joining(",")))
                        .append(")");
                return sql.toString();
            }
            String updates = columns.stream()
                    .filter(column -> !effectiveKeys.contains(column)
                            && !excludeUpdates.contains(column))
                    .map(column -> quote + column + quote + "=VALUES(" + quote + column + quote + ")")
                    .collect(Collectors.joining(","));
            if (DPUtil.empty(updates)) {
                String key = effectiveKeys.get(0);
                updates = quote + key + quote + "=" + quote + key + quote;
            }
            return insert + " ON DUPLICATE KEY UPDATE " + updates;
        }

        private List<String> effectiveKeys() {
            return keys.isEmpty() ? List.of("id") : keys;
        }

        private String quote() {
            return url.startsWith("jdbc:postgresql:") || url.startsWith("jdbc:dm:")
                    ? "\"" : "`";
        }

        private String quotedTable() {
            String quote = quote();
            return Arrays.stream(table.split("\\."))
                    .map(item -> quote + item + quote)
                    .collect(Collectors.joining("."));
        }
    }
}
