package org.apache.spark.sql.execution.datasources.jdbc;

import org.apache.spark.Partition;
import org.apache.spark.SparkContext;
import org.apache.spark.rdd.RDD;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.jdbc.JdbcDialect;
import org.apache.spark.sql.jdbc.JdbcDialects;
import org.apache.spark.sql.sources.Filter;
import org.apache.spark.sql.types.StructField;
import org.apache.spark.sql.types.StructType;

import java.util.Arrays;

public class JDBCRollRelation extends JDBCRelation {

    StructType schema;
    Partition[] parts;
    JDBCOptions jdbcOptions;
    SparkSession sparkSession;

    public JDBCRollRelation(StructType schema, Partition[] parts, JDBCOptions jdbcOptions, SparkSession sparkSession) {
        super(schema, parts, jdbcOptions, sparkSession);
        this.schema = schema;
        this.parts = parts;
        this.jdbcOptions = jdbcOptions;
        this.sparkSession = sparkSession;
    }

    @Override
    public Filter[] unhandledFilters(Filter[] filters) {
        // 当前游标读取器不把 Spark 过滤条件写入分页 SQL，必须交由 Spark 上层执行
        return filters;
    }

    @Override
    public RDD<Row> buildScan(String[] requiredColumns, Filter[] filters) {
        return scanTable(
                sparkSession.sparkContext(),
                schema,
                requiredColumns,
                parts,
                jdbcOptions);
    }

    public static RDD<Row> scanTable(
            SparkContext sc, StructType schema, String[] requiredColumns, Partition[] parts, JDBCOptions options) {
        String url = options.url();
        JdbcDialect dialect = JdbcDialects.get(url);
        return new JDBCRollRDD(
                sc,
                dialect.createConnectionFactory(options),
                schema,
                requiredColumns,
                parts,
                url,
                options
        );
    }

    public static StructType pruneSchema(StructType schema, String[] columns) {
        StructField[] fields = schema.fields();
        return new StructType(Arrays.stream(columns).map(name -> fields[schema.fieldIndex(name)]).toArray(StructField[]::new));
    }

    @Override
    public boolean needConversion() {
        return true;
    }
}
