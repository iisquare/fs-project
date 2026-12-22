package com.iisquare.fs.app.spark.batch;

import com.iisquare.fs.app.spark.helper.JDBCHelper;
import com.iisquare.fs.app.spark.stream.KafkaSourceNode;
import com.iisquare.fs.app.spark.util.SparkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.execution.datasources.jdbc.JDBCRollRelationProvider;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.Decimal;
import org.apache.spark.sql.types.StructType;
import org.junit.Test;

import java.math.BigInteger;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DataSourceNodeTests {

    @Test
    public void cypherLimitTest() {
        assertEquals("MATCH (n) RETURN n LIMIT 20",
                Neo4jSourceNode.limitedCypher("MATCH (n) RETURN n;", 20));
        assertEquals("MATCH (n) RETURN n LIMIT 10",
                Neo4jSourceNode.limitedCypher("MATCH (n) RETURN n LIMIT 500", 10));
        assertEquals("MATCH (n) RETURN n LIMIT 5",
                Neo4jSourceNode.limitedCypher("MATCH (n) RETURN n LIMIT 5", 20));
        assertEquals("MATCH (n) RETURN n LIMIT $limit",
                Neo4jSourceNode.limitedCypher("MATCH (n) RETURN n LIMIT $limit", 20));
    }

    @Test
    public void effectiveLimitTest() {
        assertEquals(20, ElasticsearchSourceNode.effectiveLimit(0, 20));
        assertEquals(10, ElasticsearchSourceNode.effectiveLimit(10, 20));
        assertEquals(10, ElasticsearchSourceNode.effectiveLimit(100, 10));
        assertEquals(0, ElasticsearchSourceNode.effectiveLimit(0, 0));
    }

    @Test
    public void kafkaServersTest() {
        KafkaSourceNode node = new KafkaSourceNode();
        node.setOptions(DPUtil.parseJSON("{\"bootstrap\":\"legacy:9092\"}"));
        assertEquals("legacy:9092", node.servers());
        node.setOptions(DPUtil.parseJSON("{\"servers\":\"modern:9092\",\"bootstrap\":\"legacy:9092\"}"));
        assertEquals("modern:9092", node.servers());
        node.setOptions(DPUtil.parseJSON("{\"offset\":\"earliest\",\"endingOffsets\":\"100\"}"));
        assertEquals("earliest", node.startingOffsets(true));
        assertEquals("100", node.endingOffsets());
        node.setOptions(DPUtil.parseJSON("{\"offset\":\"latest\"}"));
        assertEquals("earliest", node.startingOffsets(false));
        assertEquals("latest", node.startingOffsets(true));
    }

    @Test
    public void jdbcRollCompositeCursorTest() {
        StructType schema = DataTypes.createStructType(Arrays.asList(
                DataTypes.createStructField("tenant", DataTypes.StringType, false),
                DataTypes.createStructField("id", DataTypes.IntegerType, false)
        ));
        Row row = SparkUtil.row(schema, "A", 2);
        assertEquals("(tenant > 'A') OR (tenant = 'A' AND id > '2')",
                JDBCHelper.pkWhere(row, new String[]{"tenant", "id"}));
        assertEquals("(`tenant` > 'A') OR (`tenant` = 'A' AND `id` > '2')",
                JDBCHelper.pkWhere(row, new String[]{"tenant", "id"}, new String[]{"`tenant`", "`id`"}));
        assertEquals("(`tenant` > 'A''B') OR (`tenant` = 'A''B' AND `id` > '2')",
                JDBCHelper.pkWhere(new Object[]{"A'B", 2},
                        new String[]{"tenant", "id"}, new String[]{"`tenant`", "`id`"}));
        assertEquals("(tenant IS NOT NULL) OR (tenant IS NULL AND id > '2')",
                JDBCHelper.pkWhere(new Object[]{null, 2},
                        new String[]{"tenant", "id"}, new String[]{"tenant", "id"}));
        assertEquals("(tenant > 'A') OR (tenant = 'A' AND id IS NOT NULL)",
                JDBCHelper.pkWhere(new Object[]{"A", null},
                        new String[]{"tenant", "id"}, new String[]{"tenant", "id"}));
        assertEquals("(tenant > '') OR (tenant = '' AND id > '2')",
                JDBCHelper.pkWhere(new Object[]{"", 2},
                        new String[]{"tenant", "id"}, new String[]{"tenant", "id"}));
    }

    @Test
    public void jdbcRowExternalTypesTest() {
        StructType schema = DataTypes.createStructType(Arrays.asList(
                DataTypes.createStructField("id", DataTypes.createDecimalType(20, 0), false),
                DataTypes.createStructField("channel_type", DataTypes.ShortType, false),
                DataTypes.createStructField("total", DataTypes.LongType, false)
        ));
        Row row = JDBCHelper.normalizeRow(schema,
                new BigInteger("12345678901234567890"), Integer.valueOf(7), Integer.valueOf(3));
        assertTrue(row.get(0) instanceof Decimal);
        assertEquals("12345678901234567890", row.get(0).toString());
        assertEquals((short) 7, row.getShort(1));
        assertEquals(3L, row.getLong(2));
    }

    @Test
    public void jdbcRollReadConfigTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{\"sql\":\"select * from orders\",\"readMode\":\"roll\",\"rollFields\":\"tenant,id\",\"rollBatchSize\":500}"));
        node.configure();
        assertEquals(1, node.configs.size());
        assertEquals(JDBCRollRelationProvider.class.getName(), node.configs.get(0).format);
        assertEquals("tenant,id", node.configs.get(0).options.get("roll"));
        assertEquals("500", node.configs.get(0).options.get("batchSize"));
    }

    @Test
    public void jdbcRollStartAfterConfigTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders\",\"readMode\":\"roll\"," +
                "\"rollFields\":\"tenant,id\",\"rollStartEnabled\":true," +
                "\"rollStartAfter\":{\"id\":\"#{cursor}\",\"tenant\":\"A\"}" +
                "}"));
        node.configure(DPUtil.parseJSON("{\"cursor\":2}"));
        assertEquals(1, node.configs.size());
        assertEquals("[\"A\",\"2\"]", node.configs.get(0).options.get("rollStartAfter"));
    }

    @Test
    public void jdbcRollStartAfterRequiresAllFieldsTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders\",\"readMode\":\"roll\"," +
                "\"rollFields\":\"tenant,id\",\"rollStartEnabled\":true," +
                "\"rollStartAfter\":{\"tenant\":\"A\"}" +
                "}"));
        try {
            node.configure();
            fail("复合游标的起始位置缺少遍历字段时应拒绝配置");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("缺少遍历字段"));
        }
    }

    @Test
    public void jdbcRollStartAfterDisabledByDefaultTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders\",\"readMode\":\"roll\"," +
                "\"rollFields\":\"tenant,id\",\"rollStartAfter\":{\"tenant\":\"A\"}" +
                "}"));
        node.configure();
        assertFalse(node.configs.get(0).options.containsKey("rollStartAfter"));
    }

    @Test
    public void jdbcRollStartAfterSupportsNullAndEmptyStringTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders\",\"readMode\":\"roll\"," +
                "\"rollFields\":\"tenant,id\",\"rollStartEnabled\":true," +
                "\"rollStartAfter\":{\"tenant\":null,\"id\":\"\"}" +
                "}"));
        node.configure();
        assertEquals("[null,\"\"]", node.configs.get(0).options.get("rollStartAfter"));
    }

    @Test
    public void jdbcDefaultReadConfigTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{\"sql\":\"select * from orders;\"}"));
        node.configure();
        assertEquals(1, node.configs.size());
        assertEquals("jdbc", node.configs.get(0).format);
        assertEquals("select * from orders", node.configs.get(0).options.get("query"));
    }

    @Test
    public void jdbcDisabledPartitionConfigIsIgnoredTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders\",\"partitionEnabled\":false," +
                "\"partitionColumn\":\"id\",\"lowerBound\":\"1\",\"upperBound\":\"100\",\"numPartitions\":4" +
                "}"));
        node.configure();
        assertEquals(1, node.configs.size());
        assertEquals("jdbc", node.configs.get(0).format);
        assertFalse(node.configs.get(0).options.containsKey("partitionColumn"));
        assertFalse(node.configs.get(0).options.containsKey("lowerBound"));
        assertFalse(node.configs.get(0).options.containsKey("upperBound"));
        assertFalse(node.configs.get(0).options.containsKey("numPartitions"));
    }

    @Test
    public void jdbcRollRequiresFieldsTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{\"sql\":\"select * from orders\",\"readMode\":\"roll\"}"));
        try {
            node.configure();
            fail("游标分页模式缺少遍历字段时应拒绝配置");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("遍历字段"));
        }
    }

    @Test
    public void jdbcRollWithIterableConfigTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders where tenant = #{tenant}\"," +
                "\"readMode\":\"roll\",\"rollFields\":\"tenant,id\",\"iterable\":true" +
                "}"));
        node.configure(DPUtil.parseJSON("[{\"tenant\":\"A\"},{\"tenant\":\"B\"}]"));
        assertEquals(2, node.configs.size());
        assertEquals("select * from orders where tenant = A", node.configs.get(0).options.get("query"));
        assertEquals("select * from orders where tenant = B", node.configs.get(1).options.get("query"));
    }

    @Test
    public void jdbcIterableRequiresArrayTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{\"sql\":\"select * from orders\",\"iterable\":true}"));
        try {
            node.configure(DPUtil.parseJSON("{\"tenant\":\"A\"}"));
            fail("多配置遍历收到对象参数时应拒绝配置");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("数组参数"));
        }
    }

    @Test
    public void jdbcPartitionRequiresCompleteConfigTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders\",\"partitionEnabled\":true,\"partitionColumn\":\"id\"," +
                "\"lowerBound\":\"1\",\"upperBound\":\"100\"" +
                "}"));
        try {
            node.configure();
            fail("普通查询缺少分区数时应拒绝配置");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("分区数"));
        }
    }

    @Test
    public void jdbcEnabledPartitionConfigIsForwardedTest() {
        JDBCSourceNode node = new JDBCSourceNode();
        node.setOptions(DPUtil.parseJSON("{" +
                "\"sql\":\"select * from orders\",\"partitionEnabled\":true,\"partitionColumn\":\"id\"," +
                "\"lowerBound\":\"1\",\"upperBound\":\"1000\",\"numPartitions\":8" +
                "}"));
        node.configure();
        assertEquals("jdbc", node.configs.get(0).format);
        assertEquals("id", node.configs.get(0).options.get("partitionColumn"));
        assertEquals("1", node.configs.get(0).options.get("lowerBound"));
        assertEquals("1000", node.configs.get(0).options.get("upperBound"));
        assertEquals("8", node.configs.get(0).options.get("numPartitions"));
    }
}
