package org.apache.spark.sql.execution.datasources.jdbc;

import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;

public class JDBCRollRelationTests {

    private static final String URL = "jdbc:h2:mem:jdbc_roll;DB_CLOSE_DELAY=-1";
    private static SparkSession session;

    @BeforeClass
    public static void setUp() throws Exception {
        session = SparkSession.builder()
                .master("local[1]")
                .appName("jdbc-roll-test")
                .config("spark.ui.enabled", "false")
                .config("spark.sql.shuffle.partitions", "1")
                .getOrCreate();
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("drop table if exists orders");
            statement.execute("create table orders (tenant varchar(10), id int, name varchar(20), primary key (tenant, id))");
            statement.execute("insert into orders values ('A', 1, 'a1'), ('A', 2, 'a2'), ('B', 2, 'b1')");
            statement.execute("drop table if exists cursor_values");
            statement.execute("create table cursor_values (tenant varchar(10), id varchar(10), name varchar(20))");
            statement.execute("insert into cursor_values values " +
                    "(null, '', 'n0'), (null, 'a', 'na'), ('', '', 'e0'), ('', 'b', 'eb'), ('A', '', 'a0')");
        }
    }

    @AfterClass
    public static void tearDown() {
        if (null != session) session.stop();
        session = null;
    }

    @Test
    public void compositeRollSupportsProjectionAndFilter() {
        Map<String, String> options = new LinkedHashMap<>();
        options.put("url", URL);
        options.put("driver", "org.h2.Driver");
        options.put("user", "sa");
        options.put("password", "");
        options.put("query", "select tenant, id, name from orders");
        options.put("roll", "tenant,id");
        options.put("batchSize", "2");

        Dataset<Row> dataset = session.read()
                .format(JDBCRollRelationProvider.class.getName())
                .options(options)
                .load();
        List<String> names = dataset
                .filter("id > 1")
                .select("name")
                .orderBy("name")
                .collectAsList()
                .stream()
                .map(row -> row.getString(0))
                .collect(Collectors.toList());
        assertEquals(List.of("a2", "b1"), names);
    }

    @Test
    public void compositeRollStartsStrictlyAfterGivenCursor() {
        Map<String, String> options = new LinkedHashMap<>();
        options.put("url", URL);
        options.put("driver", "org.h2.Driver");
        options.put("user", "sa");
        options.put("password", "");
        options.put("query", "select tenant, id, name from orders");
        options.put("roll", "tenant,id");
        options.put("batchSize", "1");
        options.put("rollStartAfter", "[\"A\",1]");

        Dataset<Row> dataset = session.read()
                .format(JDBCRollRelationProvider.class.getName())
                .options(options)
                .load();
        List<String> names = dataset
                .collectAsList()
                .stream()
                .map(row -> row.getString(2))
                .collect(Collectors.toList());
        assertEquals(List.of("a2", "b1"), names);
    }

    @Test
    public void compositeRollSupportsNullAndEmptyStringCursors() {
        Map<String, String> options = new LinkedHashMap<>();
        options.put("url", URL);
        options.put("driver", "org.h2.Driver");
        options.put("user", "sa");
        options.put("password", "");
        options.put("query", "select tenant, id, name from cursor_values");
        options.put("roll", "tenant,id");
        options.put("batchSize", "1");
        options.put("rollStartAfter", "[null,\"\"]");

        Dataset<Row> dataset = session.read()
                .format(JDBCRollRelationProvider.class.getName())
                .options(options)
                .load();
        List<String> names = dataset
                .collectAsList()
                .stream()
                .map(row -> row.getString(2))
                .collect(Collectors.toList());
        assertEquals(List.of("na", "e0", "eb", "a0"), names);
    }
}
