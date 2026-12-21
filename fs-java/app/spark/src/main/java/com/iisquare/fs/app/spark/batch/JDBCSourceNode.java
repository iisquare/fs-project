package com.iisquare.fs.app.spark.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.iisquare.fs.app.spark.core.SparkRunner;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.app.spark.util.SparkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.DAGCore;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.source.AbstractJDBCSource;
import com.iisquare.fs.base.dag.util.DAGUtil;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.execution.datasources.jdbc.JDBCRollRelationProvider;

import java.util.*;

/**
 * @see(https://spark.apache.org/docs/latest/sql-data-sources-jdbc.html)
 * fetchSize参数生效前提：
 *  - MySQL：启用流式读，即使Spark仅迭代部分记录，在ResultsetRowsStreaming.close()时仍会强制清空其余的记录。
 *      com.mysql.jdbc.Statement.enableStreamingResults() -> {
 *          setFetchSize(Integer.MIN_VALUE);
 *          setResultSetType(ResultSet.TYPE_FORWARD_ONLY);
 *      }
 *  - Postgres：@see(https://jdbc.postgresql.org/documentation/head/query.html#fetchsize-example)
 *      setAutoCommit(false);
 */
public class JDBCSourceNode extends AbstractJDBCSource<Dataset<Row>> {

    static final String READ_MODE_QUERY = "query";
    static final String READ_MODE_ROLL = "roll";
    static final int DEFAULT_ROLL_BATCH_SIZE = 1000;

    static final class ReadConfig {
        final String format;
        final Map<String, String> options;

        ReadConfig(String format, Map<String, String> options) {
            this.format = format;
            this.options = options;
        }
    }

    List<ReadConfig> configs = new ArrayList<>();

    @Override
    public DAGType<Dataset<Row>> outputType() {
        return SparkTypes.DATASET;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        JsonNode merged = DAGUtil.mergeConfig(configs);
        JsonNode config = DPUtil.empty(kvConfigPrefix) ? merged : DPUtil.value(merged, kvConfigPrefix);
        if (!DPUtil.empty(kvConfigPrefix) && (null == config || config.isMissingNode())) {
            throw new IllegalArgumentException("数据库读取节点的参数前缀不存在：" + kvConfigPrefix);
        }
        boolean iterable = this.options.at("/iterable").asBoolean(false);
        if (!iterable) {
            config = DPUtil.arrayNode().add(config);
        } else if (!isIterableConfig(config)) {
            throw new IllegalArgumentException("多配置遍历需要数组参数；请让上游直接输出数组，或将参数前缀指向数组字段");
        }
        if (!config.iterator().hasNext()) {
            throw new IllegalArgumentException("数据库读取节点未获取到有效配置");
        }
        Iterator<JsonNode> iterator = config.iterator();
        while (iterator.hasNext()) {
            JsonNode options = DAGUtil.formatOptions(this.options.deepCopy(), iterator.next());
            String readMode = options.at("/readMode").asText(READ_MODE_QUERY).trim().toLowerCase(Locale.ROOT);
            if (!READ_MODE_QUERY.equals(readMode) && !READ_MODE_ROLL.equals(readMode)) {
                throw new IllegalArgumentException("不支持的数据库读取模式：" + readMode);
            }
            boolean roll = READ_MODE_ROLL.equals(readMode);
            Map<String, String> cfg = new LinkedHashMap<>();
            cfg.put("url", options.at("/url").asText());
            String query = options.at("/sql").asText("").trim();
            if (DPUtil.empty(query)) {
                throw new IllegalArgumentException("数据库读取节点的查询语句不能为空");
            }
            while (query.endsWith(";")) query = query.substring(0, query.length() - 1).trim();
            int debugLimit = options.at("/debugLimit").asInt(0);
            if (debugLimit > 0) {
                query = "SELECT * FROM (" + query + ") fs_debug_source LIMIT " + debugLimit;
            }
            cfg.put("query", query);
            cfg.put("driver", DAGCore.jdbcDriver(options.at("/driver").asText()));
            cfg.put("user", options.at("/username").asText());
            cfg.put("password", options.at("/password").asText());
            if (roll) {
                String[] fields = DPUtil.explode(",", options.at("/rollFields").asText(""));
                if (fields.length == 0) {
                    throw new IllegalArgumentException("游标分页模式必须配置遍历字段");
                }
                Set<String> unique = new LinkedHashSet<>();
                for (String field : fields) {
                    if (!unique.add(field)) {
                        throw new IllegalArgumentException("游标分页的遍历字段不能重复：" + field);
                    }
                }
                int rollBatchSize = options.at("/rollBatchSize").asInt(DEFAULT_ROLL_BATCH_SIZE);
                if (rollBatchSize < 1) {
                    throw new IllegalArgumentException("游标分页的每页条数必须大于 0");
                }
                cfg.put("roll", String.join(",", fields));
                cfg.put("batchSize", String.valueOf(rollBatchSize));
                String rollStartAfter = normalizeRollStartAfter(options.at("/rollStartAfter"), fields);
                if (null != rollStartAfter) {
                    cfg.put("rollStartAfter", rollStartAfter);
                }
            } else {
                String partitionColumn = options.at("/partitionColumn").asText();
                if (!DPUtil.empty(partitionColumn)) {
                    String lowerBound = options.at("/lowerBound").asText();
                    String upperBound = options.at("/upperBound").asText();
                    int numPartitions = options.at("/numPartitions").asInt(0);
                    if (DPUtil.empty(lowerBound) || DPUtil.empty(upperBound) || numPartitions < 1) {
                        throw new IllegalArgumentException("普通查询配置分区字段时，必须同时填写下界、上界和大于 0 的分区数");
                    }
                    cfg.put("partitionColumn", partitionColumn);
                    cfg.put("lowerBound", lowerBound);
                    cfg.put("upperBound", upperBound);
                    cfg.put("numPartitions", String.valueOf(numPartitions));
                } else if (!DPUtil.empty(options.at("/lowerBound").asText(""))
                        || !DPUtil.empty(options.at("/upperBound").asText(""))
                        || options.at("/numPartitions").asInt(0) > 0) {
                    throw new IllegalArgumentException("普通查询配置分区参数时，必须填写分区字段");
                }
            }
            // setFetchSize(Integer.MIN_VALUE) -> ((com.mysql.jdbc.Statement) statement).enableStreamingResults()
            cfg.put("fetchsize", String.valueOf(options.at("/fetchSize").asInt(0)));
            String format = roll ? JDBCRollRelationProvider.class.getName() : "jdbc";
            this.configs.add(new ReadConfig(format, cfg));
        }
        return true;
    }

    /**
     * 起始位置以遍历字段名为键，按遍历字段顺序转换为游标值数组。
     */
    private String normalizeRollStartAfter(JsonNode start, String[] fields) {
        if (null == start || start.isMissingNode() || start.isNull()) return null;
        if (start.isTextual() && DPUtil.empty(start.asText())) return null;
        if (!start.isObject()) {
            throw new IllegalArgumentException("游标分页的起始位置必须按遍历字段填写为 JSON 对象，例如 {\"id\":100}");
        }
        if (start.size() == 0) return null;
        Map<String, JsonNode> values = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> iterator = start.fields();
        while (iterator.hasNext()) {
            Map.Entry<String, JsonNode> entry = iterator.next();
            String matched = null;
            for (String field : fields) {
                if (field.equalsIgnoreCase(entry.getKey())) {
                    matched = field;
                    break;
                }
            }
            if (null == matched) {
                throw new IllegalArgumentException("游标分页的起始位置包含未知遍历字段：" + entry.getKey());
            }
            if (null != values.put(matched, entry.getValue())) {
                throw new IllegalArgumentException("游标分页的起始位置重复配置遍历字段：" + matched);
            }
        }
        for (String field : fields) {
            if (values.containsKey(field)) continue;
            throw new IllegalArgumentException("游标分页的起始位置缺少遍历字段：" + field);
        }
        ArrayNode normalized = DPUtil.arrayNode();
        for (String field : fields) {
            JsonNode value = values.get(field);
            if (null == value || value.isNull() || !value.isValueNode()) {
                throw new IllegalArgumentException("游标分页的起始位置字段值不能为空：" + field);
            }
            normalized.add(value);
        }
        return DPUtil.stringify(normalized);
    }

    private boolean isIterableConfig(JsonNode config) {
        if (null == config || config.isMissingNode() || config.isNull()) return false;
        if (config.isArray()) return true;
        if (!config.isObject()) return false;
        Iterator<String> names = config.fieldNames();
        while (names.hasNext()) {
            if (!names.next().matches("\\d+")) return false;
        }
        return true;
    }

    @Override
    public Dataset<Row> process() {
        SparkSession session = runner(SparkRunner.class).session();
        List<Dataset<Row>> list = new ArrayList<>();
        for (ReadConfig config : configs) {
            Dataset<Row> dataset = session.read().format(config.format).options(config.options).load();
            list.add(dataset);
        }
        return SparkUtil.union(list);
    }
}
