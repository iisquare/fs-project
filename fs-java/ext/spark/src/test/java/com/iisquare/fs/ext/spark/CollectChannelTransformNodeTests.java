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

public class CollectChannelTransformNodeTests {

    private static SparkSession session;

    @BeforeClass
    public static void setUp() {
        session = SparkSession.builder()
                .appName("collect-channel-transform-test")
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
    public void transformsAndAggregatesCollectChannels() {
        StructType schema = new StructType(new StructField[]{
                DataTypes.createStructField("id", DataTypes.LongType, false),
                DataTypes.createStructField("channel_name", DataTypes.StringType, true),
                DataTypes.createStructField("channel_url", DataTypes.StringType, true),
                DataTypes.createStructField("official_url", DataTypes.StringType, true),
                DataTypes.createStructField("domain", DataTypes.StringType, true),
                DataTypes.createStructField("channel_type", DataTypes.IntegerType, true),
                DataTypes.createStructField("belong", DataTypes.StringType, true),
                DataTypes.createStructField("status", DataTypes.IntegerType, true)
        });
        List<Row> data = Arrays.asList(
                RowFactory.create(1L, "A 政府", "http://www.gov-only.gov.cn/", "http://www.gov-only.gov.cn", "www.gov-only.gov.cn", 1, "A 单位", 1),
                RowFactory.create(2L, "A 企业", null, "https://www.enterprise-a.example/", "www.enterprise-a.example", 4, "", 1),
                RowFactory.create(3L, "A 新闻", "https://news.example.com/list/", "https://news.example.com/news/2024/", "news.example.com", 3, "A 报社", 0),
                RowFactory.create(4L, "A 官媒", null, "www.media.gov.cn/index.html", "www.media.gov.cn?bad=1", 2, "A 融媒体", 1),
                RowFactory.create(5L, "A 公司", null, "https://www.company.com/shop/123?x=1", "WWW.COMPANY.COM:443", 4, "", 1),
                RowFactory.create(6L, "A 公司二店", null, "https://www.company.com/shop/456", "www.company.com", 4, "", 1),
                RowFactory.create(7L, "无效地址", null, "not a valid url", "", 4, "", 1),
                RowFactory.create(8L, "其他渠道", null, "https://other.example.org/", "other.example.org", 9, "", 2),
                RowFactory.create(9L, " \"人民 网\" ", null, "https://www.people.com.cn/", "www.people.com.cn", 2, "中央互联网新闻信息服务单位", 1),
                RowFactory.create(10L, "“湖南 日报”", null, "https://www.hunan-daily.example/", "www.hunan-daily.example", 2, "湖南", 1),
                RowFactory.create(11L, "长沙市 新闻网", null, "https://www.changsha-news.example/", "www.changsha-news.example", 2, "湖南", 1),
                RowFactory.create(12L, "\"代县 融媒体中心\"", null, "https://www.daixian.example/", "www.daixian.example", 2, "山西", 1)
        );
        DatasetSource source = new DatasetSource(session.createDataFrame(data, schema));
        CollectChannelTransformNode node = new CollectChannelTransformNode();
        node.getSources().add(source);

        Dataset<Row> result = node.process();
        assertEquals(Arrays.asList(
                "name", "domain", "path", "url", "category",
                "status", "description", "created_time", "updated_time"
        ), Arrays.asList(result.columns()));
        List<Row> rows = result.orderBy("domain").collectAsList();
        assertEquals(9, rows.size());
        Map<String, Row> byDomain = rows.stream().collect(Collectors.toMap(
                row -> row.getAs("domain"), Function.identity()
        ));

        assertNull(byDomain.get("www.gov-only.gov.cn"));
        Row enterpriseA = byDomain.get("www.enterprise-a.example");
        assertEquals("A企业", enterpriseA.getAs("name"));
        assertEquals("enterprise", enterpriseA.getAs("category"));

        Row news = byDomain.get("news.example.com");
        assertEquals("/news/", news.getAs("path"));
        assertEquals("media", news.getAs("category"));
        assertEquals(2, ((Number) news.getAs("status")).intValue());
        String newsUrls = news.getAs("url");
        assertTrue(newsUrls.contains("https://news.example.com/list/"));
        assertTrue(newsUrls.contains("https://news.example.com/news/2024/"));

        Row officialMedia = byDomain.get("www.media.gov.cn");
        assertEquals("/", officialMedia.getAs("path"));
        assertEquals("official-media", officialMedia.getAs("category"));
        assertEquals("A官媒", officialMedia.getAs("name"));
        assertEquals(2, ((Number) officialMedia.getAs("status")).intValue());
        assertEquals("https://www.media.gov.cn/index.html", officialMedia.getAs("url"));

        Row centralMedia = byDomain.get("www.people.com.cn");
        assertEquals("人民网", centralMedia.getAs("name"));
        assertEquals(1, ((Number) centralMedia.getAs("status")).intValue());
        Row provincialMedia = byDomain.get("www.hunan-daily.example");
        assertEquals("湖南日报", provincialMedia.getAs("name"));
        assertEquals(1, ((Number) provincialMedia.getAs("status")).intValue());
        Row municipalMedia = byDomain.get("www.changsha-news.example");
        assertEquals("长沙市新闻网", municipalMedia.getAs("name"));
        assertEquals(1, ((Number) municipalMedia.getAs("status")).intValue());
        Row countyMedia = byDomain.get("www.daixian.example");
        assertEquals("代县融媒体中心", countyMedia.getAs("name"));
        assertEquals(2, ((Number) countyMedia.getAs("status")).intValue());

        Row company = byDomain.get("www.company.com");
        assertEquals("/shop/", company.getAs("path"));
        assertEquals("A公司", company.getAs("name"));
        assertEquals("enterprise", company.getAs("category"));
        assertEquals(2, ((String) company.getAs("url")).split("\\n").length);

        Row other = byDomain.get("other.example.org");
        assertEquals("", other.getAs("category"));
        assertEquals(2, ((Number) other.getAs("status")).intValue());
        assertNull(byDomain.get(""));
        for (Row row : rows) {
            assertFalse("government".equals(row.getAs("category")));
            assertTrue(((Number) row.getAs("created_time")).longValue() > 1_000_000_000_000L);
            assertTrue(((String) row.getAs("url")).length() <= 2048);
        }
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
