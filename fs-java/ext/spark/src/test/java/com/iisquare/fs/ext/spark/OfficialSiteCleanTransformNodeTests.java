package com.iisquare.fs.ext.spark;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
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

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class OfficialSiteCleanTransformNodeTests {

    private static SparkSession session;

    @BeforeClass
    public static void setUp() {
        session = SparkSession.builder()
                .appName("official-site-clean-transform-test")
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
    public void keepsAllGovernmentSites() {
        StructType schema = new StructType(new StructField[]{
                DataTypes.createStructField("url", DataTypes.StringType, false),
                DataTypes.createStructField("title", DataTypes.StringType, true)
        });
        List<Row> data = Arrays.asList(
                RowFactory.create("https://kjt.ah.gov.cn/", "安徽省科学技术厅 - 政策文件"),
                RowFactory.create("https://kjt.ah.gov.cn/index.html", "安徽省科学技术厅"),
                RowFactory.create("https://kjt.ah.gov.cn/kjzx/index.html", "科技动态"),
                RowFactory.create("https://gxt.shandong.gov.cn/", "山东省工业和信息化厅"),
                RowFactory.create("https://www.dual.gov.cn/", "某市科技和工业信息化局"),
                RowFactory.create("http://fgw.jinan.gov.cn/", "关于印发《某市产业发展规划》的通知"),
                RowFactory.create("https://rsj.changzhou.gov.cn/", "关于2026年度人才项目申报的通知"),
                RowFactory.create("https://www.citizen.gov.cn/", "某市人民政府"),
                RowFactory.create("https://www.citizen.gov.cn/gsgg/1.html", "2026年拟认定企业名单公示"),
                RowFactory.create("https://www.company.com/", "某科技有限公司"),
                RowFactory.create("https://notgov.cn/", "仿冒政府站点"),
                RowFactory.create("https://www.sample.gov.com.cn/a/b", "某政府服务"),
                RowFactory.create("https://www.portal.gov.cn/xwzx/1.html", "某市科技局召开会议 - 市政府"),
                RowFactory.create("https://english.gov.cn/zcfg/index.html", "Policy Documents")
        );
        DatasetSource source = new DatasetSource(session.createDataFrame(data, schema));
        OfficialSiteCleanTransformNode node = new OfficialSiteCleanTransformNode();
        node.getSources().add(source);

        Dataset<Row> result = node.process();
        assertEquals(Arrays.asList(
                "name", "domain", "path", "url", "category",
                "status", "description", "created_time", "updated_time"
        ), Arrays.asList(result.columns()));
        List<Row> rows = result.collectAsList();
        assertEquals(11, rows.size());
        Map<String, Row> byKey = rows.stream().collect(Collectors.toMap(
                row -> row.getAs("domain") + "|" + row.getAs("path"), Function.identity()
        ));

        Row scienceRoot = byKey.get("kjt.ah.gov.cn|/");
        assertNotNull(scienceRoot);
        assertEquals(2, ((String) scienceRoot.getAs("url")).split("\\n").length);
        assertNotNull(byKey.get("kjt.ah.gov.cn|/kjzx/"));
        assertNotNull(byKey.get("gxt.shandong.gov.cn|/"));
        assertNotNull(byKey.get("www.dual.gov.cn|/"));
        assertNotNull(byKey.get("fgw.jinan.gov.cn|/"));
        assertNotNull(byKey.get("rsj.changzhou.gov.cn|/"));
        assertNotNull(byKey.get("www.citizen.gov.cn|/"));
        assertNotNull(byKey.get("www.citizen.gov.cn|/gsgg/"));
        assertNotNull(byKey.get("www.sample.gov.com.cn|/a/"));
        assertNotNull(byKey.get("www.portal.gov.cn|/xwzx/"));
        assertNotNull(byKey.get("english.gov.cn|/zcfg/"));

        assertFalse(byKey.containsKey("www.company.com|/"));
        assertFalse(byKey.containsKey("notgov.cn|/"));
        assertEquals(1, status(byKey.get("kjt.ah.gov.cn|/")));
        assertEquals(1, status(byKey.get("kjt.ah.gov.cn|/kjzx/")));
        assertEquals(1, status(byKey.get("gxt.shandong.gov.cn|/")));
        assertEquals(1, status(byKey.get("www.dual.gov.cn|/")));
        assertEquals(1, status(byKey.get("fgw.jinan.gov.cn|/")));
        assertEquals(1, status(byKey.get("rsj.changzhou.gov.cn|/")));
        assertEquals(1, status(byKey.get("www.citizen.gov.cn|/")));
        assertEquals(1, status(byKey.get("www.citizen.gov.cn|/gsgg/")));
        assertEquals(1, status(byKey.get("www.sample.gov.com.cn|/a/")));
        assertEquals(1, status(byKey.get("www.portal.gov.cn|/xwzx/")));
        assertEquals(2, status(byKey.get("english.gov.cn|/zcfg/")));
        for (Row row : rows) {
            assertEquals("government", row.getAs("category"));
        }
    }

    private static int status(Row row) {
        return ((Number) row.getAs("status")).intValue();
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
