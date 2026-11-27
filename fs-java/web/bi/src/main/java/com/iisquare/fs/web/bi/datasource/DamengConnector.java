package com.iisquare.fs.web.bi.datasource;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;

/**
 * 达梦 DM8 JDBC 连接。
 *
 * 达梦实例内通过 schema 隔离业务对象，因此数据源配置中的 database 字段映射为
 * JDBC URL 的 schema 参数；留空时使用登录用户默认 schema。
 */
public class DamengConnector extends JDBCConnector {

    public static final String DRIVER_CLASS = "dm.jdbc.driver.DmDriver";

    public DamengConnector(String type, JsonNode config) {
        super(type, config);
    }

    @Override
    public Connection open(String database) throws Exception {
        Class.forName(DRIVER_CLASS);
        String username = config.at("/username").asText();
        String password = config.at("/password").asText();
        return DriverManager.getConnection(url(database), username, password);
    }

    @Override
    public String protocol() {
        return "dm";
    }

    @Override
    public String url(String database) {
        String url = baseUrl();
        if (DPUtil.empty(database) || containsSchema(url)) {
            return url;
        }
        String separator = url.contains("?") ? "&" : "?";
        String encodedSchema = URLEncoder.encode(database, StandardCharsets.UTF_8);
        return url + separator + "schema=" + encodedSchema;
    }

    @Override
    public String driverClassName() {
        return DRIVER_CLASS;
    }

    private boolean containsSchema(String url) {
        String lower = url.toLowerCase();
        return lower.contains("?schema=") || lower.contains("&schema=");
    }
}
