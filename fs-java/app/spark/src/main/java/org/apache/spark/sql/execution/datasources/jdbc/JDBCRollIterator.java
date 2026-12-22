package org.apache.spark.sql.execution.datasources.jdbc;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.helper.JDBCHelper;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.FileUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.spark.Partition;
import org.apache.spark.TaskContext;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.jdbc.JdbcDialect;
import org.apache.spark.sql.jdbc.JdbcDialects;
import scala.Function0;
import scala.collection.AbstractIterator;

import java.io.Closeable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;

@Slf4j
public class JDBCRollIterator extends AbstractIterator<Row> implements Closeable {

    JDBCRollRDD rdd;
    Partition thePart;
    TaskContext context;

    boolean closed = false;
    ResultSet rs = null;
    PreparedStatement stmt = null;
    Connection conn;
    Row latest = null;
    String[] pks = new String[]{"id"};
    String[] quotedPks;
    Object[] startAfter;

    public JDBCRollIterator(JDBCRollRDD rdd, Partition thePart, TaskContext context) {
        this.rdd = rdd;
        this.thePart = thePart;
        this.context = context;
        String roll = (String) rdd.options.parameters().getOrElse("roll", (Function0<String>) () -> "");
        String[] pks = DPUtil.explode(",", roll);
        if (pks.length > 0) {
            this.pks = pks;
        }
        JdbcDialect dialect = JdbcDialects.get(rdd.url);
        String[] schemaFields = rdd.schema.fieldNames();
        String[] resolvedPks = new String[this.pks.length];
        Set<String> unique = new HashSet<>();
        for (int index = 0; index < this.pks.length; index++) {
            String resolved = null;
            for (String field : schemaFields) {
                if (field.equalsIgnoreCase(this.pks[index])) {
                    if (null != resolved && !resolved.equals(field)) {
                        throw new IllegalArgumentException("游标分页的遍历字段匹配到多个结果列：" + this.pks[index]);
                    }
                    resolved = field;
                }
            }
            if (null == resolved) {
                throw new IllegalArgumentException("游标分页的遍历字段不存在于查询结果：" + this.pks[index]);
            }
            if (!unique.add(resolved)) {
                throw new IllegalArgumentException("游标分页的遍历字段重复：" + resolved);
            }
            resolvedPks[index] = resolved;
        }
        this.pks = resolvedPks;
        quotedPks = new String[this.pks.length];
        for (int index = 0; index < this.pks.length; index++) {
            quotedPks[index] = dialect.quoteIdentifier(this.pks[index]);
        }
        String rollStartAfter = (String) rdd.options.parameters().getOrElse(
                "rollStartAfter", (Function0<String>) () -> "");
        startAfter = parseStartAfter(rollStartAfter);
        conn = rdd.getConnection.apply(thePart.index());
    }

    private Object[] parseStartAfter(String text) {
        if (DPUtil.empty(text)) return null;
        JsonNode node = DPUtil.parseJSON(text);
        if (null == node || !node.isArray() || node.size() != pks.length) {
            throw new IllegalArgumentException("游标分页的起始位置必须包含全部遍历字段的值");
        }
        Object[] values = new Object[pks.length];
        for (int index = 0; index < pks.length; index++) {
            JsonNode value = node.get(index);
            if (null == value || (!value.isNull() && !value.isValueNode())) {
                throw new IllegalArgumentException("游标分页的起始位置字段值必须是标量或 null：" + pks[index]);
            }
            values[index] = value.isNull() ? null : DPUtil.toJSON(value, Object.class);
        }
        return values;
    }

    @Override
    public void close() {
        if (closed) return;
        FileUtil.close(rs, stmt, conn);
        closed = true;
    }

    @Override
    public boolean hasNext() {
        try {
            if (null == rs || !rs.next()) {
                return take();
            }
            return true;
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Row next() {
        try {
            latest = JDBCHelper.row(rs, rdd.schema);
            return rdd.project(latest);
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public boolean take() throws SQLException {
        FileUtil.close(rs, stmt);
        String cursorWhere;
        if (null == latest) {
            cursorWhere = JDBCHelper.pkWhere(startAfter, pks, quotedPks);
        } else {
            cursorWhere = JDBCHelper.pkWhere(latest, pks, quotedPks);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("select * from ").append(rdd.options.tableOrQuery()).append(" where (");
        sb.append(cursorWhere);
        sb.append(") order by ");
        // 所有数据库统一按 NULL 最小处理，保证游标比较条件与排序规则一致
        for (int index = 0; index < quotedPks.length; index++) {
            if (index > 0) sb.append(", ");
            sb.append("case when ").append(quotedPks[index])
                    .append(" is null then 0 else 1 end, ").append(quotedPks[index]);
        }
        sb.append(" limit ").append(rdd.options.batchSize()).append(";");
        String sql = sb.toString();
        log.debug(sql);
        stmt = conn.prepareStatement(sql);
        stmt.setFetchSize(rdd.options.fetchSize());
        stmt.setQueryTimeout(rdd.options.queryTimeout());
        rs = stmt.executeQuery();
        return rs.next();
    }

}
