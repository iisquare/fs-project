package com.iisquare.fs.ext.spark;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGSource;
import com.iisquare.fs.base.dag.core.DAGType;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.RowFactory;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.StructField;
import org.apache.spark.sql.types.StructType;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class SiteEntryRegionCleanTransformNodeTests {

    private static SparkSession session;

    @BeforeClass
    public static void setUp() {
        session = SparkSession.builder()
                .appName("site-entry-region-clean-transform-test")
                .master("local[1]")
                .config("spark.ui.enabled", "false")
                .config("spark.sql.shuffle.partitions", "2")
                .getOrCreate();
        session.sparkContext().setLogLevel("ERROR");
    }

    @AfterClass
    public static void tearDown() {
        if (null != session) session.stop();
    }

    @Test
    public void cleansRegionLevelAndBelongingRegionFromName() throws Exception {
        StructType entrySchema = new StructType(new StructField[]{
                DataTypes.createStructField("id", DataTypes.IntegerType, false),
                DataTypes.createStructField("name", DataTypes.StringType, true)
        });
        List<Row> entries = Arrays.asList(
                RowFactory.create(1, "安徽省科学技术厅"),
                RowFactory.create(2, "合肥市人民政府"),
                RowFactory.create(3, "蜀山区人民政府"),
                RowFactory.create(4, "南京市鼓楼区人民政府"),
                RowFactory.create(5, "鼓楼区人民政府"),
                RowFactory.create(6, "中华人民共和国国家发展和改革委员会"),
                RowFactory.create(7, "国家统计局"),
                RowFactory.create(8, "国家统计局安徽调查总队"),
                RowFactory.create(9, "广西壮族自治区人民政府"),
                RowFactory.create(10, "湘西土家族苗族自治州人民政府"),
                RowFactory.create(11, "湘西州人民政府"),
                RowFactory.create(12, "河南蒙古族自治县人民政府"),
                RowFactory.create(13, "海南藏族自治州人民政府"),
                RowFactory.create(14, "北京市朝阳区人民政府"),
                RowFactory.create(15, "北京人民政府"),
                RowFactory.create(16, "某科技有限公司"),
                RowFactory.create(17, "中国气象局"),
                RowFactory.create(18, "东乡县人民政府"),
                RowFactory.create(19, "鄂温克旗人民政府")
        );

        List<Row> regions = Arrays.asList(
                region(100, "北京市", 0, 0),
                region(102, "朝阳区", 100, 2),
                region(340000000, "安徽省", 0, 0),
                region(340100000, "合肥市", 340000000, 1),
                region(340104000, "蜀山区", 340100000, 2),
                region(320000000, "江苏省", 0, 0),
                region(320100000, "南京市", 320000000, 1),
                region(320106000, "鼓楼区", 320100000, 2),
                region(320300000, "徐州市", 320000000, 1),
                region(320302000, "鼓楼区", 320300000, 2),
                region(450000000, "广西壮族自治区", 0, 0),
                region(430000000, "湖南省", 0, 0),
                region(433100000, "湘西土家族苗族自治州", 430000000, 1),
                region(630000000, "青海省", 0, 0),
                region(632300000, "黄南藏族自治州", 630000000, 1),
                region(632324000, "河南蒙古族自治县", 632300000, 2),
                region(632500000, "海南藏族自治州", 630000000, 1),
                region(460000000, "海南省", 0, 0),
                region(620000000, "甘肃省", 0, 0),
                region(622900000, "临夏回族自治州", 620000000, 1),
                region(622926000, "东乡族自治县", 622900000, 2),
                region(150000000, "内蒙古自治区", 0, 0),
                region(150700000, "呼伦贝尔市", 150000000, 1),
                region(150724000, "鄂温克族自治旗", 150700000, 2)
        );

        String url = "jdbc:h2:mem:site_entry_region_clean;DB_CLOSE_DELAY=-1";
        prepareRegions(url, regions);
        SiteEntryRegionCleanTransformNode node = new SiteEntryRegionCleanTransformNode();
        assertTrue(node.configure(
                datasourceConfig("其他数据库", "jdbc:h2:mem:site_entry_region_other;DB_CLOSE_DELAY=-1"),
                datasourceConfig(SiteEntryRegionCleanTransformNode.REGION_DATASOURCE_NAME, url)
        ));
        node.getSources().add(new DatasetSource(session.createDataFrame(entries, entrySchema)));

        Dataset<Row> result = node.process();
        assertEquals(Arrays.asList(
                "id", "region_level", "province_id", "city_id", "district_id", "updated_time"
        ), Arrays.asList(result.columns()));
        List<Row> rows = result.collectAsList();
        assertEquals(17, rows.size());
        Map<Integer, Row> byId = rows.stream().collect(Collectors.toMap(
                row -> row.getAs("id"), Function.identity()
        ));

        assertRegion(byId.get(1), "province", 340000000, null, null);
        assertRegion(byId.get(2), "city", 340000000, 340100000, null);
        assertRegion(byId.get(3), "district", 340000000, 340100000, 340104000);
        assertRegion(byId.get(4), "district", 320000000, 320100000, 320106000);
        assertNull(byId.get(5));
        assertRegion(byId.get(6), "national", null, null, null);
        assertRegion(byId.get(7), "national", null, null, null);
        assertRegion(byId.get(8), "province", 340000000, null, null);
        assertRegion(byId.get(9), "province", 450000000, null, null);
        assertRegion(byId.get(10), "city", 430000000, 433100000, null);
        assertRegion(byId.get(11), "city", 430000000, 433100000, null);
        assertRegion(byId.get(12), "district", 630000000, 632300000, 632324000);
        assertRegion(byId.get(13), "city", 630000000, 632500000, null);
        assertRegion(byId.get(14), "district", 100, null, 102);
        assertRegion(byId.get(15), "province", 100, null, null);
        assertNull(byId.get(16));
        assertRegion(byId.get(17), "national", null, null, null);
        assertRegion(byId.get(18), "district", 620000000, 622900000, 622926000);
        assertRegion(byId.get(19), "district", 150000000, 150700000, 150724000);

        for (Row row : rows) {
            assertTrue(((Number) row.getAs("updated_time")).longValue() > 1_000_000_000_000L);
        }
    }

    @Test
    public void requiresInjectedDatasourceConfiguration() {
        SiteEntryRegionCleanTransformNode node = new SiteEntryRegionCleanTransformNode();
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class, node::configure
        );
        assertTrue(error.getMessage().contains("数据源配置"));
    }

    private static JsonNode datasourceConfig(String nodeName, String url) {
        return DPUtil.parseJSON("{"
                + "\"kind\":\"datasource\","
                + "\"configNodeName\":\"" + nodeName + "\","
                + "\"name\":\"地域字典库\","
                + "\"type\":\"mysql\","
                + "\"connection\":{"
                + "\"url\":\"" + url + "\","
                + "\"driver\":\"org.h2.Driver\","
                + "\"username\":\"sa\","
                + "\"password\":\"\""
                + "},"
                + "\"pool\":{\"maximumPoolSize\":2,\"minimumIdle\":1,"
                + "\"connectionTimeoutMs\":5000}"
                + "}");
    }

    private static void prepareRegions(String url, List<Row> regions) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE fs_dim_region ("
                    + "id INT PRIMARY KEY, name VARCHAR(255), parent_id INT, level INT)");
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO fs_dim_region (id, name, parent_id, level) VALUES (?, ?, ?, ?)"
            )) {
                for (Row region : regions) {
                    insert.setInt(1, ((Number) region.get(0)).intValue());
                    insert.setString(2, region.getString(1));
                    insert.setInt(3, ((Number) region.get(2)).intValue());
                    insert.setInt(4, ((Number) region.get(3)).intValue());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }
    }

    private static Row region(int id, String name, int parentId, int level) {
        return RowFactory.create(id, name, parentId, level);
    }

    private static void assertRegion(
            Row row, String level, Integer provinceId, Integer cityId, Integer districtId
    ) {
        assertNotNull(row);
        assertEquals(level, row.getAs("region_level"));
        assertEquals(provinceId, row.getAs("province_id"));
        assertEquals(cityId, row.getAs("city_id"));
        assertEquals(districtId, row.getAs("district_id"));
    }

    private static class DatasetSource extends DAGSource<Dataset<Row>> {

        private final Dataset<Row> dataset;

        private DatasetSource(Dataset<Row> dataset) {
            this.dataset = dataset;
            setResult(dataset);
        }

        @Override
        public DAGType<Dataset<Row>> outputType() {
            return SparkTypes.DATASET;
        }

        @Override
        public boolean configure(JsonNode... configs) {
            return true;
        }

        @Override
        public Dataset<Row> process() {
            return dataset;
        }
    }
}
