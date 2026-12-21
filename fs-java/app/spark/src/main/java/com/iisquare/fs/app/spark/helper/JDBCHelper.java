package com.iisquare.fs.app.spark.helper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.iisquare.fs.app.spark.util.SparkUtil;
import com.iisquare.fs.base.core.tool.SQLBuilder;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.FileUtil;
import com.iisquare.fs.base.core.util.SQLUtil;
import org.apache.commons.collections.IteratorUtils;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.types.StructType;

import java.io.Closeable;
import java.io.IOException;
import java.sql.*;
import java.util.*;

public class JDBCHelper implements Closeable {

    private final Connection connection;

    public JDBCHelper(Map<String, String> config) throws Exception {
        Class.forName(config.get("driver"));
        connection = DriverManager.getConnection(config.get("url"), config.get("user"), config.get("password"));
    }

    @Override
    public void close() throws IOException {
        FileUtil.close(connection);
    }

    public Connection connection() {
        return connection;
    }

    public int batch(String table, ArrayNode arr, int batchSize, String... updateFields) throws SQLException {
        return batch(table, arr, batchSize, updateFields.length == 0, updateFields);
    }

    public int batch(String table, ArrayNode arr, int batchSize, boolean updateFull, String... updateFields) throws SQLException {
        int count = 0;
        int size = arr.size();
        ArrayNode data = DPUtil.arrayNode();
        for (int i = 0; i < size; i++) {
            data.add(arr.get(i));
            if (data.size() >= batchSize || i + 1 >= size) {
                count++;
                batch(table, data, updateFull, updateFields);
                data = DPUtil.arrayNode();
            }
        }
        return count;
    }

    public int batch(String table, ArrayNode data, String... updateFields) throws SQLException {
        return batch(table, data, updateFields.length == 0, updateFields);
    }

    public int batch(String table, ArrayNode data, boolean updateFull, String... updateFields) throws SQLException {
        Set<String> keys = new LinkedHashSet<>(IteratorUtils.toList(data.get(0).fieldNames()));
        List<String> values = new ArrayList<>();
        for (JsonNode node : data) {
            List<Object> list = new ArrayList<>();
            for (String key : keys) {
                Object value = DPUtil.toJSON(node.get(key), Object.class);
                if(null == value) {
                    value = "NULL";
                } else {
                    value = "'" + SQLUtil.escape(value.toString()) + "'";
                }
                list.add(value);
            }
            values.add("(" + DPUtil.implode(", ", DPUtil.toArray(Object.class, list)) + ")");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("INSERT INTO ").append(table);
        sb.append(" (").append(DPUtil.implode(", ", DPUtil.toArray(String.class, keys))).append(")");
        sb.append(" VALUES ").append(DPUtil.implode(", ", DPUtil.toArray(String.class, values)));
        sb.append(updateFull ? SQLBuilder.duplicateUpdate(keys) : SQLBuilder.duplicateUpdate(updateFields));
        return update(sb.toString());
    }

    public ArrayNode query(String sql) throws SQLException {
        Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery(sql);
        ArrayNode result = result(rs);
        FileUtil.close(rs, statement);
        return result;
    }

    public long number(String sql) throws SQLException {
        Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery(sql);
        long result = -1;
        if (rs.next()) {
            result = rs.getLong(1);
        }
        FileUtil.close(rs, statement);
        return result;
    }

    public int update(String sql) throws SQLException {
        Statement statement = connection.createStatement();
        int result = statement.executeUpdate(sql);
        FileUtil.close(statement);
        return result;
    }

    public static ArrayNode result(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        ArrayNode result = DPUtil.arrayNode();
        while (rs.next()) {
            Map<String, Object> item = new LinkedHashMap<>();
            for (int i = 1; i <= count; i++) {
                item.put(meta.getColumnName(i), rs.getObject(i));
            }
            result.add(DPUtil.toJSON(item));
        }
        return result;
    }

    public static Row row(ResultSet rs, StructType schema) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        Object[] values = new Object[count];
        for (int i = 1; i <= count; i++) {
            values[i - 1] = rs.getObject(i);
        }
        return SparkUtil.row(schema, values);
    }

    public static String pkWhere(Row row, String... pks) {
        return pkWhere(row, pks, pks);
    }

    /**
     * 生成复合字段的游标条件。rowFields 用于读取上一行值，sqlFields 用于按方言引用列名。
     */
    public static String pkWhere(Row row, String[] rowFields, String[] sqlFields) {
        if (null == row) return "1 = 1";
        if (null == rowFields || null == sqlFields || rowFields.length != sqlFields.length) {
            throw new IllegalArgumentException("游标字段数量不一致");
        }
        Object[] values = new Object[rowFields.length];
        for (int i = 0; i < rowFields.length; i++) {
            values[i] = row.getAs(rowFields[i]);
        }
        return pkWhere(values, rowFields, sqlFields);
    }

    /**
     * 按给定游标值生成复合字段条件，所有行均严格位于该游标之后。
     */
    public static String pkWhere(Object[] values, String[] valueFields, String[] sqlFields) {
        if (null == values) return "1 = 1";
        if (null == valueFields || null == sqlFields
                || values.length != valueFields.length || values.length != sqlFields.length) {
            throw new IllegalArgumentException("游标字段数量不一致");
        }
        List<String> list = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            List<String> items = new ArrayList<>();
            for (int j = 0; j <= i; j++) {
                Object value = values[j];
                if (null == value) {
                    throw new IllegalArgumentException("游标字段不能为空：" + valueFields[j]);
                }
                String text = SQLUtil.escape(DPUtil.parseString(value));
                items.add(String.format("%s %s '%s'", sqlFields[j], j == i ? ">" : "=", text));
            }
            list.add(String.format("(%s)", DPUtil.implode(" AND ", items)));
        }
        return DPUtil.implode(" OR ", list);
    }

}
