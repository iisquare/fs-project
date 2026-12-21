package com.iisquare.fs.base.dag.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGConfig;

import java.util.List;
import java.util.Locale;

/**
 * 数据源配置参数节点。
 *
 * 平台提交作业时根据 datasourceId 解析连接信息，本节点只负责将注入结果整理成
 * JAR 节点可消费的稳定配置协议，不产生数据流，也不把密码写回编排。
 */
public class DatasourceConfigNode extends DAGConfig {

    private static final List<String> CONNECTION_FIELDS = List.of(
            "url", "driver", "uri", "uris", "servers", "nodes", "hosts", "bootstrap",
            "username", "password", "database", "authSource",
            "securityProtocol", "saslMechanism", "saslJaasConfig",
            "consumerProperties", "producerProperties",
            "host", "port", "method", "contentType", "headers", "params",
            "payloadForm", "pageRequestField", "pageSizeRequestField",
            "totalResponseField", "pageResponseField", "pageSizeResponseField",
            "connectTimeout", "readTimeout", "timeout", "sslVerify"
    );

    @Override
    public JsonNode process() {
        String type = options.at("/datasourceType").asText("").trim().toLowerCase(Locale.ROOT);
        ObjectNode result = DPUtil.objectNode();
        result.put("kind", "datasource");
        result.put("configNodeId", getId());
        result.put("configNodeName", getName());
        result.put("datasourceId", options.at("/datasourceId").asInt(0));
        result.put("name", options.at("/datasourceName").asText(""));
        result.put("type", type);

        ObjectNode connection = result.putObject("connection");
        for (String field : CONNECTION_FIELDS) {
            JsonNode value = options.get(field);
            if (null != value && !value.isNull()) connection.set(field, value.deepCopy());
        }
        result.set("pool", pool(type));
        return result;
    }

    private ObjectNode pool(String type) {
        ObjectNode pool = DPUtil.objectNode();
        boolean mongodb = "mongodb".equals(type);
        boolean elasticsearch = "elasticsearch".equals(type);
        pool.put("maximumPoolSize", positive("maximumPoolSize",
                mongodb ? 20 : elasticsearch ? 20 : 4));
        pool.put("minimumIdle", nonNegative("minimumIdle",
                1));
        pool.put("connectionTimeoutMs", positive("connectionTimeoutMs", 5000));
        pool.put("validationTimeoutMs", positive("validationTimeoutMs", 2000));
        pool.put("idleTimeoutMs", nonNegative("idleTimeoutMs",
                mongodb ? 600000 : elasticsearch ? 120000 : 120000));
        pool.put("maxLifetimeMs", nonNegative("maxLifetimeMs",
                mongodb ? 0 : elasticsearch ? 0 : 240000));
        pool.put("keepaliveTimeMs", nonNegative("keepaliveTimeMs",
                mongodb || elasticsearch ? 0 : 60000));
        pool.put("leakDetectionThresholdMs",
                nonNegative("leakDetectionThresholdMs", 0));
        return pool;
    }

    private int positive(String key, int fallback) {
        int value = options.at("/" + key).asInt(fallback);
        return value > 0 ? value : fallback;
    }

    private long nonNegative(String key, long fallback) {
        long value = options.at("/" + key).asLong(fallback);
        return Math.max(0L, value);
    }
}
