package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.elasticsearch.util.ElasticsearchUtil;
import com.iisquare.fs.base.jpa.util.JPAUtil;
import com.iisquare.fs.base.web.mvc.ServiceBase;
import com.iisquare.fs.base.web.util.RpcUtil;
import com.iisquare.fs.web.bi.dao.DiagramDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Datasource;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.bi.datasource.DatasourceConnector;
import com.iisquare.fs.web.bi.datasource.ElasticsearchConnector;
import com.iisquare.fs.web.bi.datasource.JDBCConnector;
import com.iisquare.fs.web.bi.datasource.KafkaConnector;
import com.iisquare.fs.web.bi.datasource.MongoDBConnector;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import com.iisquare.fs.web.core.rpc.FlinkRpc;
import com.iisquare.fs.web.core.rpc.KGRpc;
import com.iisquare.fs.web.core.rpc.SparkRpc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.apache.http.util.EntityUtils;
import org.bson.Document;
import org.elasticsearch.client.Request;
import org.elasticsearch.client.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Service
public class DAGService extends ServiceBase {

    private static final Logger log = LoggerFactory.getLogger(DAGService.class);

    @Autowired
    DiagramDao diagramDao;
    @Autowired
    ClusterService clusterService;
    @Autowired
    JobService jobService;
    @Autowired
    DeploymentService deploymentService;
    @Autowired
    DatasourceService datasourceService;
    @Autowired
    AlarmService alarmService;
    @Autowired
    JarCatalogService jarCatalogService;
    @Autowired
    ExcelFileService excelFileService;
    @Autowired
    DefaultRbacService rbacService;
    @Autowired
    SparkRpc sparkRpc;
    @Autowired
    FlinkRpc flinkRpc;
    @Autowired
    KGRpc kgRpc;
    @Value("${fs.bi.debug.preview-limit:20}")
    int debugPreviewLimit;
    @Value("${fs.bi.jar.debug-expire:21600000}")
    int jarDebugExpire;
    @Value("${fs.bi.excel.runtime-expire:21600000}")
    int excelRuntimeExpire;

    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*$");
    private static final int MAX_TABLE_ROWS = 1000;

    private static final class MongoDatabaseDiscovery {
        final List<String> names;
        final boolean complete;

        MongoDatabaseDiscovery(List<String> names, boolean complete) {
            this.names = names;
            this.complete = complete;
        }
    }

    /**
     * 兼容旧接口：按流程默认集群提交
     */
    public Map<String, Object> run(Integer id) {
        return run(id, DPUtil.buildMap(), null, Job.TRIGGER_MANUAL);
    }

    /**
     * 提交流批计算作业：根据流程配置选择计算引擎与目标集群
     */
    public Map<String, Object> run(Integer id, Map<?, ?> param, HttpServletRequest request, String triggerType) {
        Diagram diagram = JPAUtil.findById(diagramDao, id, Diagram.class);
        if (null == diagram || 1 != diagram.getStatus()) {
            return ApiUtil.result(404, "编排流程不存在或已禁用", id);
        }
        ObjectNode frame = diagram(id, DPUtil.objectNode());
        if (null == frame) return ApiUtil.result(404, "编排流程不存在或已禁用", id);
        int clusterId = DPUtil.parseInt(param.get("clusterId"));
        if (clusterId < 1) clusterId = DPUtil.parseInt(diagram.getClusterId());
        Cluster cluster = clusterService.info(clusterId);
        frame.set("cluster", clusterNode(cluster, diagram.getEngine(), diagram.getResourceAmount()));
        frame.put("clusterId", clusterId);
        frame.set("data", param.containsKey("data") ? DPUtil.toJSON(param.get("data")) : DPUtil.objectNode());
        if (param.containsKey("diagramUrl")) frame.put("diagramUrl", DPUtil.parseString(param.get("diagramUrl")));
        int uid = null == request ? 0 : rbacUid(request);
        Deployment deployment = deploymentService.find(diagram.getId(), null == cluster ? 0 : cluster.getId());
        Map<String, Object> conflict = deploymentConflict(deployment);
        if (null != conflict) return conflict;
        deployment = deploymentService.prepare(diagram, cluster, uid);
        ObjectNode executionFrame = frame.deepCopy();
        String datasourceError = resolveDatasources(executionFrame);
        if (!DPUtil.empty(datasourceError)) return ApiUtil.result(1003, datasourceError, id);
        String ontologyError = resolveOntologies(executionFrame);
        if (!DPUtil.empty(ontologyError)) return ApiUtil.result(1003, ontologyError, id);
        String excelError = resolveExcelFiles(executionFrame, excelRuntimeExpire);
        if (!DPUtil.empty(excelError)) return ApiUtil.result(1003, excelError, id);
        int attemptNo = null == deployment ? 1 : deploymentService.nextAttempt(deployment.getId());
        Job job = jobService.create(diagram, cluster, triggerType, frame.at("/data"), frame,
                uid, null == deployment ? null : deployment.getId(), attemptNo, null);
        deploymentService.bind(deployment, job);
        prepareRemoteSubmission(job, executionFrame);
        return submit(job, diagram, executionFrame, triggerType);
    }

    /**
     * 指定节点调试：仅执行至目标节点，返回各节点输出结果
     */
    public Map<String, Object> debug(Integer id, Map<?, ?> param, HttpServletRequest request) {
        Diagram diagram = JPAUtil.findById(diagramDao, id, Diagram.class);
        if (null == diagram || 1 != diagram.getStatus()) {
            return ApiUtil.result(404, "编排流程不存在或已禁用", id);
        }
        String nodeId = DPUtil.trim(DPUtil.parseString(param.get("nodeId")));
        if (DPUtil.empty(nodeId)) return ApiUtil.result(1001, "调试节点不能为空", nodeId);
        ObjectNode frame = diagram(id, DPUtil.objectNode());
        if (null == frame) return ApiUtil.result(404, "编排流程不存在或已禁用", id);
        frame.set("cluster", clusterNode(null, diagram.getEngine(), diagram.getResourceAmount()));
        frame.put("debug", nodeId);
        int previewLimit = DPUtil.parseInt(param.get("previewLimit"));
        if (previewLimit < 1) previewLimit = debugPreviewLimit;
        previewLimit = Math.max(1, Math.min(previewLimit, 1000));
        frame.put("debugLimit", previewLimit);
        frame.set("data", param.containsKey("data") ? DPUtil.toJSON(param.get("data")) : DPUtil.objectNode());
        ObjectNode executionFrame = frame.deepCopy();
        String datasourceError = resolveDatasources(executionFrame);
        if (!DPUtil.empty(datasourceError)) return ApiUtil.result(1003, datasourceError, id);
        String ontologyError = resolveOntologies(executionFrame);
        if (!DPUtil.empty(ontologyError)) return ApiUtil.result(1003, ontologyError, id);
        String jarError = resolveJars(executionFrame, jarDebugExpire);
        if (!DPUtil.empty(jarError)) return ApiUtil.result(1003, jarError, id);
        String excelError = resolveExcelFiles(executionFrame, excelRuntimeExpire);
        if (!DPUtil.empty(excelError)) return ApiUtil.result(1003, excelError, id);
        int uid = null == request ? 0 : rbacUid(request);
        Job job = jobService.create(diagram, null, Job.TRIGGER_DEBUG, frame.at("/data"), frame, uid);
        long started = System.currentTimeMillis();
        log.info("[bi-dag-debug] submit job={} diagram={} engine={} node={} limit={}",
                job.getId(), id, diagram.getEngine(), nodeId, previewLimit);
        Map<String, Object> result = submit(diagram.getEngine(), executionFrame);
        log.info("[bi-dag-debug] response job={} code={} elapsed={}ms",
                job.getId(), ApiUtil.code(result), System.currentTimeMillis() - started);
        if (ApiUtil.succeed(result)) {
            JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
            if (data.path("succeeded").asBoolean(true)) {
                jobService.debugged(job, data.at("/outputs"));
            } else {
                String message = data.path("message").asText("节点调试失败");
                jobService.failed(job, message);
            }
        } else {
            jobService.failed(job, ApiUtil.message(result));
            alarmService.alarm(job, Job.TRIGGER_DEBUG, ApiUtil.message(result));
        }
        result.put("job", job.getId());
        return result;
    }

    /**
     * 返回已展开数据源的执行配置。
     * 控制器只会在开发/测试环境通过本机回环地址暴露该结果。
     */
    public Map<String, Object> executionDiagram(Integer id) {
        ObjectNode frame = diagram(id, DPUtil.objectNode());
        if (null == frame) return ApiUtil.result(404, "编排流程不存在或已禁用", id);
        String datasourceError = resolveDatasources(frame);
        if (!DPUtil.empty(datasourceError)) return ApiUtil.result(1003, datasourceError, id);
        String ontologyError = resolveOntologies(frame);
        if (!DPUtil.empty(ontologyError)) return ApiUtil.result(1003, ontologyError, id);
        return ApiUtil.result(0, null, frame);
    }

    /**
     * 读取数据源可选择的资源名称：关系库表/视图、MongoDB 集合、ES 索引或 Kafka 主题。
     * 资源枚举只认请求中的 database；数据源默认数据库不参与这里，便于浏览全部可访问库。
     */
    public Map<String, Object> tables(Map<?, ?> param) {
        int datasourceId = DPUtil.parseInt(param.get("datasourceId"));
        String requestedDatabase = DPUtil.trim(DPUtil.parseString(param.get("database")));
        if (datasourceId < 1) return ApiUtil.result(1001, "数据源不能为空", datasourceId);
        Datasource datasource = datasourceService.info(datasourceId);
        if (null == datasource || !Integer.valueOf(1).equals(datasource.getStatus())) {
            return ApiUtil.result(404, "数据源不存在或已禁用", datasourceId);
        }
        JsonNode config = DPUtil.parseJSON(datasource.getContent());
        DatasourceConnector<?> connector = DatasourceConnector.connector(datasource.getType(), config);
        if (connector instanceof JDBCConnector jdbc) return jdbcResources(datasource, jdbc, requestedDatabase);
        if (connector instanceof MongoDBConnector mongo) return mongoResources(datasource, mongo, requestedDatabase);
        if (connector instanceof ElasticsearchConnector elasticsearch) return elasticsearchResources(datasource, elasticsearch);
        if (connector instanceof KafkaConnector kafka) return kafkaResources(datasource, kafka, config);
        return ApiUtil.result(1003, "当前数据源类型不支持获取资源名称", datasource.getType());
    }

    private Map<String, Object> jdbcResources(
            Datasource datasource, JDBCConnector jdbc, String requestedDatabase) {
        int datasourceId = datasource.getId();
        try (Connection connection = jdbc.open()) {
            String catalog = DPUtil.trim(connection.getCatalog());
            String schema = null;
            try {
                schema = DPUtil.trim(connection.getSchema());
            } catch (Exception ignored) {
                // 部分驱动不支持 JDBC 4.1 Schema，保持 null 由 DatabaseMetaData 推断
            }
            ObjectNode result = DPUtil.objectNode();
            result.put("datasourceId", datasourceId);
            result.put("datasourceType", datasource.getType());
            result.put("resourceType", "TABLE");
            result.put("resourceLabel", "表");
            result.put("supportsColumns", true);
            result.put("catalog", catalog);
            result.put("schema", DPUtil.parseString(schema));
            ArrayNode tables = result.putArray("tables");
            Set<String> names = new HashSet<>();
            boolean truncated = false;
            DatabaseMetaData meta = connection.getMetaData();
            boolean mysqlLike = "mysql".equals(datasource.getType()) || "doris".equals(datasource.getType());
            boolean postgresql = isPostgresql(datasource.getType());
            boolean schemaQualified = isSchemaQualified(datasource.getType());
            List<String> catalogs = new ArrayList<>();
            if (!DPUtil.empty(requestedDatabase)) {
                catalogs.add(requestedDatabase);
            } else {
                try (ResultSet resultSet = meta.getCatalogs()) {
                    while (resultSet.next()) {
                        String name = DPUtil.trim(resultSet.getString("TABLE_CAT"));
                        if (DPUtil.empty(name) || (mysqlLike && isSystemDatabase(name))) continue;
                        catalogs.add(name);
                    }
                }
            }
            if (catalogs.isEmpty()) catalogs.add(DPUtil.empty(catalog) ? null : catalog);
            result.put("databaseConfigured", !DPUtil.empty(requestedDatabase));
            ArrayNode databaseNames = result.putArray("databaseNames");
            for (String currentCatalog : catalogs) {
                if (!DPUtil.empty(currentCatalog)) databaseNames.add(currentCatalog);
            }
            // MySQL/Doris 枚举多个 Catalog；PostgreSQL 展示当前数据库下的全部业务 Schema。
            String metaSchema = null;
            for (String currentCatalog : catalogs) {
                Connection targetConnection = connection;
                boolean closeTarget = false;
                try {
                    DatabaseMetaData targetMeta = meta;
                    if (postgresql && !DPUtil.empty(currentCatalog)) {
                        targetConnection = jdbc.open(currentCatalog);
                        closeTarget = true;
                        targetMeta = targetConnection.getMetaData();
                    }
                    try (ResultSet resultSet = targetMeta.getTables(
                            DPUtil.empty(currentCatalog) ? null : currentCatalog,
                            metaSchema,
                            "%", new String[]{"TABLE", "VIEW"})) {
                        while (resultSet.next()) {
                            if (tables.size() >= MAX_TABLE_ROWS) {
                                truncated = true;
                                break;
                            }
                            String name = DPUtil.trim(resultSet.getString("TABLE_NAME"));
                            if (DPUtil.empty(name)) continue;
                            String tableCatalog = DPUtil.trim(resultSet.getString("TABLE_CAT"));
                            if (DPUtil.empty(tableCatalog)) tableCatalog = DPUtil.parseString(currentCatalog);
                            String tableSchema = DPUtil.trim(resultSet.getString("TABLE_SCHEM"));
                            if (schemaQualified && isSystemSchema(datasource.getType(), tableSchema)) continue;
                            String qualifiedName = qualifiedTableName(datasource.getType(), tableCatalog, tableSchema, name);
                            String resourceKey = tableCatalog + "\u0000" + tableSchema + "\u0000" + name;
                            if (!names.add(resourceKey.toLowerCase())) continue;
                            ObjectNode table = tables.addObject();
                            table.put("name", name);
                            table.put("catalog", tableCatalog);
                            table.put("schema", tableSchema);
                            table.put("qualifiedName", qualifiedName);
                            table.put("value", qualifiedName);
                            table.put("quotedName", quoteTableName(datasource.getType(), tableCatalog, tableSchema, name));
                            table.put("type", resultSet.getString("TABLE_TYPE"));
                            table.put("remark", DPUtil.parseString(resultSet.getString("REMARKS")));
                        }
                    }
                } catch (Exception e) {
                    if (!DPUtil.empty(requestedDatabase)) throw e;
                } finally {
                    if (closeTarget) jdbc.close(targetConnection);
                }
                if (truncated) break;
            }
            result.put("truncated", truncated);
            return ApiUtil.result(0, null, result);
        } catch (Exception e) {
            return ApiUtil.result(1500, "读取数据源表名失败", e.getMessage());
        }
    }

    private Map<String, Object> mongoResources(
            Datasource datasource, MongoDBConnector connector, String requestedDatabase) {
        int datasourceId = datasource.getId();
        try (var client = connector.open()) {
            String database = requestedDatabase;
            List<String> databases = new ArrayList<>();
            MongoDatabaseDiscovery discovery = null;
            if (DPUtil.empty(database)) {
                discovery = mongoDatabaseNames(client);
                for (String name : discovery.names) {
                    if (DPUtil.empty(name) || isSystemMongoDatabase(name)) continue;
                    databases.add(name);
                }
            } else {
                databases.add(database);
            }
            ObjectNode result = DPUtil.objectNode();
            result.put("datasourceId", datasourceId);
            result.put("datasourceType", datasource.getType());
            result.put("resourceType", "COLLECTION");
            result.put("resourceLabel", "集合");
            result.put("supportsColumns", false);
            result.put("catalog", database);
            result.put("schema", "");
            result.put("databaseConfigured", !DPUtil.empty(database));
            result.put("databaseEnumerationComplete", null == discovery || discovery.complete);
            ArrayNode databaseNames = result.putArray("databaseNames");
            databases.forEach(databaseNames::add);
            ArrayNode tables = result.putArray("tables");
            boolean truncated = false;
            for (String databaseName : databases) {
                for (String name : client.getDatabase(databaseName).listCollectionNames()) {
                    if (DPUtil.empty(name)) continue;
                    ObjectNode table = tables.addObject();
                    table.put("name", name);
                    table.put("catalog", databaseName);
                    table.put("schema", "");
                    table.put("qualifiedName", name);
                    table.put("value", name);
                    table.put("quotedName", name);
                    table.put("type", "COLLECTION");
                    table.put("remark", "");
                }
            }
            result.put("truncated", truncated);
            return ApiUtil.result(0, null, result);
        } catch (Exception e) {
            return ApiUtil.result(1500, "读取 MongoDB 集合失败", e.getMessage());
        }
    }

    private MongoDatabaseDiscovery mongoDatabaseNames(com.mongodb.client.MongoClient client) {
        List<String> names = new ArrayList<>();
        try {
            for (Document document : client.listDatabases().authorizedDatabasesOnly(false)) {
                names.add(document.getString("name"));
            }
            return new MongoDatabaseDiscovery(names, true);
        } catch (Exception ignored) {
            // 无 listDatabases 权限时降级为驱动默认的可见数据库列表
            for (String name : client.listDatabaseNames()) names.add(name);
            return new MongoDatabaseDiscovery(names, false);
        }
    }

    private Map<String, Object> elasticsearchResources(Datasource datasource, ElasticsearchConnector connector) {
        int datasourceId = datasource.getId();
        try (var client = connector.open()) {
            Request request = new Request("GET",
                    "/_cat/indices?format=json&h=index,status,docs.count,store.size&expand_wildcards=open,closed");
            Response response = ElasticsearchUtil.rest(client).performRequest(request);
            String body = EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);
            JsonNode indexes = DPUtil.parseJSON(body);
            if (null == indexes || !indexes.isArray()) return ApiUtil.result(1500, "索引列表响应格式异常", body);
            ObjectNode result = DPUtil.objectNode();
            result.put("datasourceId", datasourceId);
            result.put("datasourceType", datasource.getType());
            result.put("resourceType", "INDEX");
            result.put("resourceLabel", "索引");
            result.put("supportsColumns", false);
            ArrayNode tables = result.putArray("tables");
            boolean truncated = false;
            for (JsonNode item : indexes) {
                if (tables.size() >= MAX_TABLE_ROWS) {
                    truncated = true;
                    break;
                }
                String name = DPUtil.trim(item.at("/index").asText(""));
                if (DPUtil.empty(name)) continue;
                String status = item.at("/status").asText("");
                String documents = item.at("/docs.count").asText("");
                String store = item.at("/store.size").asText("");
                ObjectNode table = tables.addObject();
                table.put("name", name);
                table.put("qualifiedName", name);
                table.put("value", name);
                table.put("quotedName", name);
                table.put("type", "INDEX");
                List<String> details = new ArrayList<>();
                if (!DPUtil.empty(status)) details.add(status);
                if (!DPUtil.empty(documents)) details.add(documents + " docs");
                if (!DPUtil.empty(store)) details.add(store);
                table.put("remark", String.join(" · ", details));
            }
            result.put("truncated", truncated);
            return ApiUtil.result(0, null, result);
        } catch (Exception e) {
            return ApiUtil.result(1500, "读取 Elasticsearch 索引失败", e.getMessage());
        }
    }

    private Map<String, Object> kafkaResources(Datasource datasource, KafkaConnector connector, JsonNode config) {
        int datasourceId = datasource.getId();
        try (var client = connector.open()) {
            int timeout = Math.max(1000, config.at("/connectTimeout").asInt(5000));
            Set<String> names = client.listTopics().names().get(timeout, TimeUnit.MILLISECONDS);
            ObjectNode result = DPUtil.objectNode();
            result.put("datasourceId", datasourceId);
            result.put("datasourceType", datasource.getType());
            result.put("resourceType", "TOPIC");
            result.put("resourceLabel", "主题");
            result.put("supportsColumns", false);
            ArrayNode tables = result.putArray("tables");
            boolean truncated = false;
            for (String name : names) {
                if (tables.size() >= MAX_TABLE_ROWS) {
                    truncated = true;
                    break;
                }
                if (DPUtil.empty(name)) continue;
                ObjectNode table = tables.addObject();
                table.put("name", name);
                table.put("qualifiedName", name);
                table.put("value", name);
                table.put("quotedName", name);
                table.put("type", "TOPIC");
                table.put("remark", "");
            }
            result.put("truncated", truncated);
            return ApiUtil.result(0, null, result);
        } catch (Exception e) {
            return ApiUtil.result(1500, "读取 Kafka 主题失败", e.getMessage());
        }
    }

    private String qualifiedTableName(String datasourceType, String catalog, String schema, String table) {
        if (isSchemaQualified(datasourceType) && !DPUtil.empty(schema)) {
            return schema + "." + table;
        }
        if (!DPUtil.empty(catalog)) return catalog + "." + table;
        if (!DPUtil.empty(schema)) return schema + "." + table;
        return table;
    }

    private String quoteTableName(String datasourceType, String catalog, String schema, String table) {
        if (isSchemaQualified(datasourceType) && !DPUtil.empty(schema)) {
            return quoteIdentifier(schema, "\"") + "." + quoteIdentifier(table, "\"");
        }
        boolean doubleQuote = isDoubleQuoted(datasourceType);
        if (!DPUtil.empty(catalog)) {
            String quote = doubleQuote ? "\"" : "`";
            return quoteIdentifier(catalog, quote) + "." + quoteIdentifier(table, quote);
        }
        if (!DPUtil.empty(schema)) {
            String quote = doubleQuote ? "\"" : "`";
            return quoteIdentifier(schema, quote) + "." + quoteIdentifier(table, quote);
        }
        String quote = doubleQuote ? "\"" : "`";
        return quoteIdentifier(table, quote);
    }

    private String quoteIdentifier(String value, String quote) {
        return quote + DPUtil.parseString(value).replace(quote, quote + quote) + quote;
    }

    private boolean isPostgresql(String datasourceType) {
        return "postgresql".equals(datasourceType) || "postgres".equals(datasourceType);
    }

    private boolean isDameng(String datasourceType) {
        return "dameng".equals(datasourceType);
    }

    private boolean isSchemaQualified(String datasourceType) {
        return isPostgresql(datasourceType) || isDameng(datasourceType);
    }

    private boolean isDoubleQuoted(String datasourceType) {
        return isSchemaQualified(datasourceType);
    }

    private boolean isSystemSchema(String datasourceType, String schema) {
        if (isDameng(datasourceType)) {
            String name = DPUtil.parseString(schema).toUpperCase();
            return "SYS".equals(name)
                    || "SYSAUDITOR".equals(name)
                    || "SYSSSO".equals(name)
                    || "CTISYS".equals(name)
                    || "SYSJOB".equals(name);
        }
        return "information_schema".equals(schema)
                || "pg_catalog".equals(schema)
                || (null != schema && schema.startsWith("pg_"));
    }

    private boolean isSystemDatabase(String database) {
        String name = DPUtil.parseString(database).toLowerCase();
        return "information_schema".equals(name)
                || "mysql".equals(name)
                || "performance_schema".equals(name)
                || "sys".equals(name);
    }

    private boolean isSystemMongoDatabase(String database) {
        String name = DPUtil.parseString(database).toLowerCase();
        return "admin".equals(name) || "local".equals(name) || "config".equals(name);
    }

    /**
     * 读取字段映射下游 JDBC 目标表的列定义，供画布按连线生成目标字段。
     */
    public Map<String, Object> columns(Map<?, ?> param) {
        int datasourceId = DPUtil.parseInt(param.get("datasourceId"));
        String table = DPUtil.trim(DPUtil.parseString(param.get("table")));
        if (datasourceId < 1) return ApiUtil.result(1001, "目标数据源不能为空", datasourceId);
        if (DPUtil.empty(table)) return ApiUtil.result(1002, "目标表不能为空", table);
        Datasource datasource = datasourceService.info(datasourceId);
        if (null == datasource || !Integer.valueOf(1).equals(datasource.getStatus())) {
            return ApiUtil.result(404, "目标数据源不存在或已禁用", datasourceId);
        }
        JsonNode config = DPUtil.parseJSON(datasource.getContent());
        DatasourceConnector<?> connector = DatasourceConnector.connector(datasource.getType(), config);
        if (!(connector instanceof JDBCConnector jdbc)) {
            return ApiUtil.result(1003, "仅关系型数据源支持读取目标表字段", datasource.getType());
        }
        String[] parts = table.replace("`", "").replace("\"", "").split("\\.");
        String catalog = null;
        String schema = null;
        String name = parts[parts.length - 1];
        try (Connection connection = jdbc.open()) {
            catalog = connection.getCatalog();
            try {
                schema = connection.getSchema();
            } catch (Exception ignored) {
                // 部分驱动不支持 JDBC 4.1 Schema，回退为 null 由 DatabaseMetaData 推断
            }
            if (parts.length >= 3) {
                catalog = parts[parts.length - 3];
                schema = parts[parts.length - 2];
            } else if (parts.length == 2) {
                if (isSchemaQualified(datasource.getType())) schema = parts[0];
                else catalog = parts[0];
            }
            ObjectNode result = DPUtil.objectNode();
            result.put("datasourceId", datasourceId);
            result.put("table", table);
            ArrayNode columns = result.putArray("columns");
            DatabaseMetaData meta = connection.getMetaData();
            Map<Integer, String> primaryKeyMap = new TreeMap<>();
            try (ResultSet primaryKeys = meta.getPrimaryKeys(catalog, schema, name)) {
                while (primaryKeys.next()) {
                    String columnName = primaryKeys.getString("COLUMN_NAME");
                    if (!DPUtil.empty(columnName)) {
                        primaryKeyMap.put(primaryKeys.getInt("KEY_SEQ"), columnName);
                    }
                }
            } catch (Exception ignored) {
                // 部分驱动或视图不支持读取主键，不影响字段结构展示
            }
            try (ResultSet resultSet = meta.getColumns(catalog, schema, name, "%")) {
                while (resultSet.next()) {
                    ObjectNode column = columns.addObject();
                    String columnName = resultSet.getString("COLUMN_NAME");
                    column.put("name", columnName);
                    String typeName = resultSet.getString("TYPE_NAME");
                    String className = "";
                    try {
                        className = resultSet.getString("CLASS_NAME");
                    } catch (Exception ignored) {
                        // 非标准可选列，使用 TYPE_NAME 交由前端推断
                    }
                    column.put("type", typeName);
                    column.put("className", DPUtil.empty(className) ? typeName : className);
                    column.put("nullable", resultSet.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls);
                    column.put("remark", DPUtil.parseString(resultSet.getString("REMARKS")));
                    column.put("index", resultSet.getInt("ORDINAL_POSITION"));
                    column.put("primaryKey", primaryKeyMap.values().stream()
                            .anyMatch(primary -> primary.equalsIgnoreCase(columnName)));
                }
            }
            ArrayNode primaryKeys = result.putArray("primaryKeys");
            primaryKeyMap.values().forEach(primaryKeys::add);
            if (columns.isEmpty()) {
                return ApiUtil.result(1004, "目标表不存在或没有可读取字段", table);
            }
            return ApiUtil.result(0, null, result);
        } catch (Exception e) {
            return ApiUtil.result(1500, "读取目标表字段失败", e.getMessage());
        }
    }

    Map<String, Object> submit(Job job, Diagram diagram, ObjectNode frame, String triggerType) {
        Map<String, Object> result;
        try {
            result = submit(diagram.getEngine(), frame);
        } catch (Exception e) {
            String detail = DPUtil.trim(e.getMessage());
            if (DPUtil.empty(detail)) detail = e.getClass().getSimpleName();
            String message = "提交计算服务异常：" + detail;
            ObjectNode data = DPUtil.objectNode();
            data.put("message", message);
            data.put("exception", e.getClass().getName());
            data.put("job", job.getId());
            data.put("state", Job.STATE_UNKNOWN);
            jobService.unknown(job, message, data);
            alarmService.alarm(job, "SUBMIT_EXCEPTION", message);
            deploymentService.touch(job, message);
            Map<String, Object> failed = ApiUtil.result(1500, message, data);
            failed.put("job", job.getId());
            return failed;
        }
        if (!ApiUtil.succeed(result)) {
            jobService.failed(job, ApiUtil.message(result));
            alarmService.alarm(job, "SUBMIT_FAILED", ApiUtil.message(result));
            deploymentService.touch(job, ApiUtil.message(result));
            result.put("job", job.getId());
            return result;
        }
        JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
        String remoteId = remoteJobId(data);
        // 远程、流式以及计算服务在后台执行的本地批处理均为异步提交。
        // 兼容旧版计算服务：未返回 asynchronous 的本地批处理仍按同步完成后即终态处理。
        boolean asynchronous = "remote".equals(frame.at("/cluster/mode").asText(""))
                || "stream".equals(diagram.getModel())
                || data.path("asynchronous").asBoolean(false);
        String state = asynchronous ? Job.STATE_RUNNING : Job.STATE_FINISHED;
        if (asynchronous && DPUtil.empty(remoteId)) {
            String message = "作业已提交，但计算服务未返回远程作业标识，无法自动同步运行状态";
            jobService.unknown(job, message, data);
            deploymentService.touch(job, message);
            result.put("job", job.getId());
            result.put("state", Job.STATE_UNKNOWN);
            result.put("message", message);
            return result;
        }
        jobService.submitted(job, remoteId, state, data);
        result.put("job", job.getId());
        result.put("state", state);
        return result;
    }

    /**
     * 从远程提交返回结果中提取作业标识
     */
    public String remoteJobId(JsonNode data) {
        if (null == data || data.isNull()) return "";
        if (data.isTextual()) return data.asText();
        for (String field : new String[]{"JobId", "jobid", "jobId", "submissionId"}) {
            if (data.has(field) && !data.get(field).isNull()) return data.get(field).asText();
        }
        // 流式作业可能返回多个流查询，取首个查询的标识
        JsonNode queries = data.at("/queries");
        if (queries.isArray() && queries.size() > 0) {
            for (String field : new String[]{"submissionId", "jobId", "id"}) {
                if (queries.get(0).has(field) && !queries.get(0).get(field).isNull()) {
                    return queries.get(0).get(field).asText();
                }
            }
        }
        return "";
    }

    /**
     * 构造传递给计算引擎的集群配置节点
     */
    public ObjectNode clusterNode(Cluster cluster, String engine) {
        return clusterNode(cluster, engine, 0);
    }

    /**
     * 构造集群配置，并把编排级资源申请覆盖到本次提交使用的临时配置。
     * resourceAmount 为 0 时保持集群默认值，不改变旧编排的提交行为。
     */
    public ObjectNode clusterNode(Cluster cluster, String engine, Integer resourceAmount) {
        ObjectNode node = DPUtil.objectNode();
        int amount = null == resourceAmount ? 0 : Math.max(0, resourceAmount);
        node.put("resourceAmount", amount);
        // 集群选择本身就是远程执行的唯一入口；本地执行不再依赖集群记录。
        if (null == cluster) {
            node.put("mode", "local");
            return node;
        }
        node.put("mode", "remote");
        JsonNode content = DPUtil.parseJSON(cluster.getContent());
        if (content.isObject()) node.setAll((ObjectNode) content);
        node.remove("jar");
        node.remove("entryClass");
        node.put("resourceAmount", amount);
        // 编排入口由平台固定，避免集群配置中的历史值覆盖运行版本。
        node.put("entryClass", "flink".equals(engine)
                ? "com.iisquare.fs.app.flink.FlinkApplication"
                : "com.iisquare.fs.app.spark.SparkApplication");
        return node;
    }

    /**
     * 将编排节点选择的数据源展开为计算引擎所需的连接参数。
     *
     * 该转换只作用于提交和调试时的临时 frame，不写回编排内容，也不向前端回传数据源密码。
     * 未配置 datasourceId 的旧编排继续使用节点自身的 options，保持向后兼容。
     */
    private String resolveDatasources(ObjectNode frame) {
        JsonNode nodes = frame.get("nodes");
        if (null == nodes || !nodes.isArray()) return null;
        Map<Integer, Datasource> cache = new HashMap<>();
        for (JsonNode item : nodes) {
            if (!item.isObject()) continue;
            ObjectNode node = (ObjectNode) item;
            ObjectNode options = (ObjectNode) node.get("options");
            if (null == options || !options.isObject()) continue;
            int datasourceId = options.at("/datasourceId").asInt(0);
            if (datasourceId < 1) continue;
            Datasource datasource = cache.get(datasourceId);
            if (null == datasource) {
                datasource = datasourceService.info(datasourceId);
                cache.put(datasourceId, datasource);
            }
            String nodeName = node.at("/name").asText(node.at("/id").asText("未命名节点"));
            if (null == datasource || !Integer.valueOf(1).equals(datasource.getStatus())) {
                return String.format("节点“%s”引用的数据源不存在或已禁用", nodeName);
            }
            String error = applyDatasource(options, node.at("/type").asText(), datasource);
            if (!DPUtil.empty(error)) {
                return String.format("节点“%s”%s", nodeName, error);
            }
        }
        return null;
    }

    /**
     * 调试执行时按 jarId 重新签发临时文件地址，只改写本次执行的临时 frame。
     * 未配置 jarId 的节点继续保留原 jarURI，以兼容本地 classpath 和外部地址。
     */
    String resolveJars(ObjectNode frame, int expire) {
        JsonNode nodes = frame.get("nodes");
        if (null == nodes || !nodes.isArray()) return null;
        Map<String, String> urls = new HashMap<>();
        for (JsonNode item : nodes) {
            if (!item.isObject() || !"Jar".equals(item.at("/type").asText())) continue;
            JsonNode optionsNode = item.get("options");
            if (null == optionsNode || !optionsNode.isObject()) continue;
            ObjectNode options = (ObjectNode) optionsNode;
            String jarId = DPUtil.trim(options.at("/jarId").asText(""));
            if (DPUtil.empty(jarId)) continue;
            String url = urls.get(jarId);
            if (null == url) {
                url = jarCatalogService.temporaryUrl(jarId, expire);
                urls.put(jarId, null == url ? "" : url);
            }
            if (DPUtil.empty(url)) {
                String name = item.at("/name").asText(item.at("/id").asText("未命名节点"));
                return String.format("节点“%s”引用的 JAR 不存在、已删除或无法生成临时授权链接", name);
            }
            options.put("jarURI", url);
        }
        return null;
    }

    /**
     * Excel 节点选择文件服务中的文件后，运行时按 fileId 换取远程访问地址。
     *
     * 仅改写本次提交的临时 frame，流程内容和作业快照仍保存文件标识；未配置
     * fileId 的旧流程继续使用节点原有的 path，兼容 HDFS、本地路径等地址。
     */
    String resolveExcelFiles(ObjectNode frame, int expire) {
        JsonNode nodes = frame.get("nodes");
        if (null == nodes || !nodes.isArray()) return null;
        Map<String, String> urls = new HashMap<>();
        for (JsonNode item : nodes) {
            if (!item.isObject() || !"ExcelSource".equals(item.at("/type").asText())) continue;
            JsonNode optionsNode = item.get("options");
            if (null == optionsNode || !optionsNode.isObject()) continue;
            ObjectNode options = (ObjectNode) optionsNode;
            String fileId = DPUtil.trim(options.at("/fileId").asText(""));
            if (DPUtil.empty(fileId)) continue;
            String url = urls.get(fileId);
            if (null == url) {
                url = excelFileService.temporaryUrl(fileId, expire);
                urls.put(fileId, null == url ? "" : url);
            }
            if (DPUtil.empty(url)) {
                String name = item.at("/name").asText(item.at("/id").asText("未命名节点"));
                return String.format("节点“%s”引用的 Excel 文件不存在、已删除或无法生成远程访问链接", name);
            }
            options.put("path", url);
        }
        return null;
    }

    private String applyDatasource(ObjectNode options, String nodeType, Datasource datasource) {
        JsonNode config = DPUtil.parseJSON(datasource.getContent());
        if (null == config || !config.isObject()) {
            return String.format("引用的数据源“%s”配置格式异常", datasource.getName());
        }
        String type = datasource.getType();
        if ("DatasourceConfig".equals(nodeType)) {
            return applyDatasourceConfig(options, datasource, config, type);
        }
        // 实际执行与资源枚举语义不同：节点显式值优先，其次使用数据源默认数据库构建连接。
        switch (nodeType) {
            case "JDBCSource":
            case "JDBCSink": {
                if (!isDatasourceType(type, "mysql", "doris", "postgresql", "postgres", "dameng")) {
                    return "只能引用 MySQL、Doris、PostgreSQL 或达梦数据源";
                }
                String host = config.at("/host").asText();
                if (DPUtil.empty(host)) return String.format("引用的数据源“%s”缺少主机地址", datasource.getName());
                JDBCConnector jdbc = (JDBCConnector) DatasourceConnector.connector(type, config);
                options.put("url", jdbc.url(config.at("/database").asText("")));
                options.put("driver", jdbc.driverClassName());
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                return null;
            }
            case "MySQLCapture": {
                if (!"mysql".equals(type)) return "只能引用 MySQL 数据源";
                String host = config.at("/host").asText();
                if (DPUtil.empty(host)) return String.format("引用的数据源“%s”缺少主机地址", datasource.getName());
                options.put("hostname", host);
                options.put("port", config.at("/port").asInt(3306));
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                options.put("database", config.at("/database").asText(""));
                if (DPUtil.empty(options.at("/databaseList").asText(""))
                        && DPUtil.empty(options.at("/database").asText(""))) {
                    options.put("databaseList", ".*");
                }
                return null;
            }
            case "PostgreSQLCapture": {
                if (!isDatasourceType(type, "postgresql", "postgres")) return "只能引用 PostgreSQL 数据源";
                String host = config.at("/host").asText();
                if (DPUtil.empty(host)) return String.format("引用的数据源“%s”缺少主机地址", datasource.getName());
                options.put("hostname", host);
                options.put("port", config.at("/port").asInt(5432));
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                String database = options.at("/database").asText("");
                if (DPUtil.empty(database)) database = config.at("/database").asText("");
                if (DPUtil.empty(database)) {
                    return String.format("引用的数据源“%s”未指定数据库，请在节点中填写数据库", datasource.getName());
                }
                options.put("database", database);
                return null;
            }
            case "MongoCapture": {
                if (!"mongodb".equals(type)) return "只能引用 MongoDB 数据源";
                String uri = new MongoDBConnector(type, config).connectionUrl();
                String hosts = mongoHosts(uri);
                if (DPUtil.empty(hosts)) return String.format("引用的数据源“%s”缺少主机地址", datasource.getName());
                options.put("hosts", hosts);
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                if (uri.startsWith("mongodb+srv://")) options.put("scheme", "mongodb+srv");
                String connectionOptions = mongoOptions(uri);
                if (!DPUtil.empty(connectionOptions)) options.put("connectionOptions", connectionOptions);
                if (DPUtil.empty(options.at("/databaseList").asText(""))) {
                    String database = config.at("/database").asText("");
                    if (DPUtil.empty(database)) database = mongoDatabase(uri);
                    if (!DPUtil.empty(database)) options.put("databaseList", database);
                }
                return null;
            }
            case "MongoSource":
            case "MongoSink": {
                if (!"mongodb".equals(type)) return "只能引用 MongoDB 数据源";
                String uri = new MongoDBConnector(type, config).connectionUrl();
                if (DPUtil.empty(uri)) return String.format("引用的数据源“%s”缺少连接地址", datasource.getName());
                options.put("uri", uri);
                String database = options.at("/database").asText("");
                if (DPUtil.empty(database)) database = config.at("/database").asText("");
                if (DPUtil.empty(database)) database = mongoDatabase(uri);
                if (DPUtil.empty(database)) return String.format("引用的数据源“%s”未指定数据库", datasource.getName());
                options.put("database", database);
                return null;
            }
            case "ElasticsearchSource":
            case "ElasticsearchSink": {
                if (!"elasticsearch".equals(type)) return "只能引用 Elasticsearch 数据源";
                String uris = config.at("/uris").asText("");
                if (DPUtil.empty(uris)) return String.format("引用的数据源“%s”缺少服务地址", datasource.getName());
                options.put("servers", uris);
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                if (DPUtil.empty(options.at("/collection").asText()) && options.has("index")) {
                    options.set("collection", options.get("index"));
                }
                return null;
            }
            case "Neo4jSource":
            case "Neo4jSink":
            case "OntologySource":
            case "OntologySink": {
                if (!"neo4j".equals(type)) return "只能引用 Neo4j 数据源";
                String uri = config.at("/uri").asText("");
                if (DPUtil.empty(uri)) uri = config.at("/url").asText("");
                if (DPUtil.empty(uri)) return String.format("引用的数据源“%s”缺少连接地址", datasource.getName());
                options.put("uri", uri);
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                options.put("database", config.at("/database").asText(""));
                options.put("connectTimeout", config.at("/connectTimeout").asInt(3000));
                options.put("maxConnectionLifetime", config.at("/maxConnectionLifetime").asInt(3600000));
                options.put("maxSize", config.at("/maxSize").asInt(20));
                return null;
            }
            case "KafkaSource":
            case "KafkaSink": {
                if (!"kafka".equals(type)) return "只能引用 Kafka 数据源";
                String servers = config.at("/servers").asText("");
                if (DPUtil.empty(servers)) servers = config.at("/bootstrap").asText("");
                if (DPUtil.empty(servers)) return String.format("引用的数据源“%s”缺少服务地址", datasource.getName());
                options.put("servers", servers);
                options.put("bootstrap", servers);
                String securityProtocol = config.at("/securityProtocol").asText("");
                boolean sasl = securityProtocol.toUpperCase().startsWith("SASL_");
                options.put("securityProtocol", securityProtocol);
                options.put("saslMechanism", sasl ? config.at("/saslMechanism").asText("") : "");
                options.put("saslJaasConfig", sasl ? config.at("/saslJaasConfig").asText("") : "");
                options.put("connectTimeout", config.at("/connectTimeout").asInt(5000));
                return null;
            }
            default:
                return String.format("不支持引用数据源“%s”", datasource.getName());
        }
    }

    /**
     * 通用数据源配置节点输出完整的连接参数；密码只存在于本次执行 frame。
     */
    String applyDatasourceConfig(
            ObjectNode options, Datasource datasource, JsonNode config, String type) {
        options.put("datasourceType", type);
        options.put("datasourceName", datasource.getName());
        switch (type) {
            case "mysql":
            case "doris":
            case "postgresql":
            case "postgres":
            case "dameng": {
                String host = config.at("/host").asText("");
                if (DPUtil.empty(host)) {
                    return String.format("引用的数据源“%s”缺少主机地址", datasource.getName());
                }
                JDBCConnector jdbc = (JDBCConnector) DatasourceConnector.connector(type, config);
                String database = config.at("/database").asText("");
                options.put("url", jdbc.url(database));
                options.put("driver", jdbc.driverClassName());
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                options.put("database", database);
                return null;
            }
            case "mongodb": {
                MongoDBConnector mongo = new MongoDBConnector(type, config);
                String uri = mongo.connectionUrl();
                if (DPUtil.empty(uri)) {
                    return String.format("引用的数据源“%s”缺少连接地址", datasource.getName());
                }
                options.put("uri", uri);
                options.put("database", config.at("/database").asText(""));
                return null;
            }
            case "elasticsearch": {
                String uris = config.at("/uris").asText("");
                if (DPUtil.empty(uris)) uris = config.at("/servers").asText("");
                if (DPUtil.empty(uris)) {
                    return String.format("引用的数据源“%s”缺少服务地址", datasource.getName());
                }
                options.put("uris", uris);
                options.put("servers", uris);
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                return null;
            }
            case "neo4j": {
                String uri = config.at("/uri").asText("");
                if (DPUtil.empty(uri)) uri = config.at("/url").asText("");
                if (DPUtil.empty(uri)) {
                    return String.format("引用的数据源“%s”缺少连接地址", datasource.getName());
                }
                options.put("uri", uri);
                options.put("username", config.at("/username").asText(""));
                options.put("password", config.at("/password").asText(""));
                options.put("database", config.at("/database").asText(""));
                options.put("connectTimeout", config.at("/connectTimeout").asInt(3000));
                return null;
            }
            case "kafka": {
                String servers = config.at("/servers").asText("");
                if (DPUtil.empty(servers)) servers = config.at("/bootstrap").asText("");
                if (DPUtil.empty(servers)) {
                    return String.format("引用的数据源“%s”缺少服务地址", datasource.getName());
                }
                options.put("servers", servers);
                options.put("bootstrap", servers);
                options.put("securityProtocol", config.at("/securityProtocol").asText(""));
                options.put("saslMechanism", config.at("/saslMechanism").asText(""));
                options.put("saslJaasConfig", config.at("/saslJaasConfig").asText(""));
                options.put("connectTimeout", config.at("/connectTimeout").asInt(5000));
                if (config.has("consumerProperties")) {
                    options.set("consumerProperties", config.get("consumerProperties").deepCopy());
                }
                if (config.has("producerProperties")) {
                    options.set("producerProperties", config.get("producerProperties").deepCopy());
                }
                return null;
            }
            case "http": {
                String url = config.at("/url").asText("");
                if (DPUtil.empty(url)) {
                    return String.format("引用的数据源“%s”缺少请求地址", datasource.getName());
                }
                options.put("url", url);
                options.put("method", config.at("/method").asText("GET"));
                options.put("contentType", config.at("/contentType").asText(""));
                options.put("connectTimeout", config.at("/timeout").asInt(3000));
                for (String field : List.of("headers", "params", "payloadForm", "timeout",
                        "pageRequestField", "pageSizeRequestField", "totalResponseField",
                        "pageResponseField", "pageSizeResponseField")) {
                    JsonNode value = config.get(field);
                    if (null != value && !value.isNull()) options.set(field, value.deepCopy());
                }
                return null;
            }
            default:
                return String.format("数据源配置节点暂不支持类型“%s”", type);
        }
    }

    /**
     * 知识图谱节点在提交时按本体定义生成 Cypher。
     *
     * 本体只用于解析实体标签、主键和字段约束，实际图数据仍写入节点所选的 Neo4j 数据源。
     * 生成后的 frame 只用于本次执行，不写回编排配置。
     */
    private String resolveOntologies(ObjectNode frame) {
        JsonNode nodes = frame.get("nodes");
        if (null == nodes || !nodes.isArray()) return null;
        Map<Integer, JsonNode> models = new HashMap<>();
        for (JsonNode item : nodes) {
            if (!item.isObject()) continue;
            ObjectNode node = (ObjectNode) item;
            String type = node.at("/type").asText("");
            if (!"OntologySource".equals(type) && !"OntologySink".equals(type)) continue;
            ObjectNode options = node.get("options") instanceof ObjectNode value ? value : DPUtil.objectNode();
            node.set("options", options);
            int ontologyId = options.at("/ontologyId").asInt(0);
            String nodeName = node.at("/name").asText(node.at("/id").asText("未命名节点"));
            if (ontologyId < 1) return String.format("知识图谱节点“%s”未选择本体", nodeName);
            JsonNode model = models.get(ontologyId);
            if (null == model) {
                try {
                    model = RpcUtil.data(kgRpc.post("/ontology/model", DPUtil.buildMap("id", ontologyId)), false);
                } catch (Exception e) {
                    return String.format("知识图谱节点“%s”读取本体失败：%s", nodeName, e.getMessage());
                }
                if (null != model && model.isObject()) models.put(ontologyId, model);
            }
            if (null == model || !model.isObject()) {
                return String.format("知识图谱节点“%s”引用的本体不存在", nodeName);
            }
            if (!DPUtil.empty(model.at("/status").asText(""))) {
                int status = model.at("/status").asInt(0);
                if (status > 0 && status != 1) {
                    return String.format("知识图谱节点“%s”引用的本体已禁用", nodeName);
                }
            }
            String entityKey = options.at("/entityLabel").asText("");
            if (DPUtil.empty(entityKey)) entityKey = options.at("/entity").asText("");
            JsonNode entity = findOntologyEntity(model.at("/entities"), entityKey);
            if (null == entity) {
                return String.format("知识图谱节点“%s”未选择有效的本体实体", nodeName);
            }
            String label = entity.at("/label").asText("");
            String primaryField = entity.at("/primaryField").asText("");
            if (!SAFE_NAME.matcher(label).matches() || !SAFE_NAME.matcher(primaryField).matches()) {
                return String.format("知识图谱节点“%s”的实体标签或主键字段不合法", nodeName);
            }
            options.put("ontologyName", model.at("/name").asText(""));
            options.put("entityLabel", label);
            options.put("entityName", entity.at("/name").asText(label));
            options.put("primaryField", primaryField);
            List<String> requiredFields = new ArrayList<>();
            List<String> allowedFields = new ArrayList<>();
            JsonNode fields = entity.at("/fields");
            if (fields.isArray()) {
                for (JsonNode field : fields) {
                    String name = field.at("/name").asText("");
                    if (!SAFE_NAME.matcher(name).matches()) continue;
                    allowedFields.add(name);
                    if (field.at("/required").asBoolean(false)) requiredFields.add(name);
                }
            }
            options.set("requiredFields", DPUtil.toJSON(requiredFields));
            options.set("allowedFields", DPUtil.toJSON(allowedFields));
            if ("OntologySource".equals(type)) {
                String error = ontologySourceOptions(options, entity);
                if (!DPUtil.empty(error)) return String.format("知识图谱节点“%s”%s", nodeName, error);
            } else {
                options.put("cypher", "UNWIND $rows AS row\n"
                        + "MERGE (n:" + quote(label) + " {" + quote(primaryField) + ": row." + quote(primaryField) + "})\n"
                        + "SET n += row");
            }
        }
        return null;
    }

    private JsonNode findOntologyEntity(JsonNode entities, String key) {
        if (null == entities || !entities.isArray() || DPUtil.empty(key)) return null;
        for (JsonNode entity : entities) {
            if (key.equals(entity.at("/label").asText(""))
                    || key.equals(entity.at("/code").asText(""))
                    || key.equals(entity.at("/id").asText(""))) {
                return entity;
            }
        }
        return null;
    }

    private String ontologySourceOptions(ObjectNode options, JsonNode entity) {
        JsonNode filters = options.get("filters");
        if (null == filters) filters = DPUtil.objectNode();
        if (filters.isTextual()) filters = DPUtil.parseJSON(filters.asText());
        if (null == filters || filters.isNull() || filters.isMissingNode()) filters = DPUtil.objectNode();
        if (!filters.isObject()) return "过滤条件必须是JSON对象";
        StringBuilder cypher = new StringBuilder("MATCH (n:")
                .append(quote(entity.at("/label").asText(""))).append(")");
        ObjectNode params = DPUtil.objectNode();
        int index = 0;
        Iterator<Map.Entry<String, JsonNode>> iterator = filters.fields();
        while (iterator.hasNext()) {
            Map.Entry<String, JsonNode> entry = iterator.next();
            if (!SAFE_NAME.matcher(entry.getKey()).matches()) {
                return "过滤字段[" + entry.getKey() + "]不合法";
            }
            if (null == findOntologyField(entity.at("/fields"), entry.getKey())) {
                return "过滤字段[" + entry.getKey() + "]未在本体中定义";
            }
            String parameter = "p" + index++;
            if (index == 1) cypher.append(" WHERE ");
            else cypher.append(" AND ");
            cypher.append("n.").append(quote(entry.getKey())).append(" = $").append(parameter);
            params.set(parameter, entry.getValue());
        }
        cypher.append(" RETURN n");
        String orderField = options.at("/orderField").asText("");
        if (!DPUtil.empty(orderField)) {
            if (!SAFE_NAME.matcher(orderField).matches()
                    || null == findOntologyField(entity.at("/fields"), orderField)) {
                return "排序字段[" + orderField + "]未在本体中定义";
            }
            String direction = "DESC".equalsIgnoreCase(options.at("/orderDirection").asText())
                    ? "DESC" : "ASC";
            cypher.append(" ORDER BY n.").append(quote(orderField)).append(" ").append(direction);
        }
        options.put("cypher", cypher.toString());
        options.set("params", params);
        return null;
    }

    private JsonNode findOntologyField(JsonNode fields, String key) {
        if (null == fields || !fields.isArray()) return null;
        for (JsonNode field : fields) {
            if (key.equals(field.at("/name").asText(""))) return field;
        }
        return null;
    }

    private String quote(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    private boolean isDatasourceType(String actual, String... expected) {
        for (String type : expected) {
            if (type.equals(actual)) return true;
        }
        return false;
    }

    private String mongoDatabase(String uri) {
        int scheme = uri.indexOf("://");
        String rest = scheme < 0 ? uri : uri.substring(scheme + 3);
        int slash = rest.indexOf('/');
        if (slash < 0) return "";
        int query = rest.indexOf('?', slash);
        String database = rest.substring(slash + 1, query < 0 ? rest.length() : query);
        return URLDecoder.decode(database, StandardCharsets.UTF_8);
    }

    private String mongoHosts(String uri) {
        int scheme = uri.indexOf("://");
        String rest = scheme < 0 ? uri : uri.substring(scheme + 3);
        int slash = rest.indexOf('/');
        String hosts = slash < 0 ? rest : rest.substring(0, slash);
        int at = hosts.lastIndexOf('@');
        if (at >= 0) hosts = hosts.substring(at + 1);
        int query = hosts.indexOf('?');
        if (query >= 0) hosts = hosts.substring(0, query);
        return hosts;
    }

    private String mongoOptions(String uri) {
        int query = uri.indexOf('?');
        return query < 0 ? "" : uri.substring(query + 1);
    }

    private Map<String, Object> submit(String engine, ObjectNode frame) {
        switch (engine) {
            case "flink":
                return RpcUtil.result(flinkRpc.post("/bi/dag", frame));
            case "spark":
                return RpcUtil.result(sparkRpc.post("/bi/dag", frame));
            default:
                return ApiUtil.result(1500, "计算引擎异常", engine);
        }
    }

    public Map<String, Object> restartSparkRuntime() {
        return RpcUtil.result(sparkRpc.post(
                "/bi/runtime/restart", DPUtil.objectNode()));
    }

    /**
     * 取消正在运行的作业
     */
    public Map<String, Object> cancel(Integer jobId) {
        Job job = jobService.info(jobId);
        if (null == job) return ApiUtil.result(404, "作业记录不存在", jobId);
        if (jobService.isTerminal(job.getState())) return ApiUtil.result(1002, "作业已结束，无需取消", job.getState());
        // 用户取消即移出管控，先撤销期望运行状态，避免远程取消期间监控线程自动拉起。
        deploymentService.stop(job);
        if (DPUtil.empty(job.getJobId())) {
            String message = "作业尚未获取远程标识，已取消本地运行并移出管控列表";
            jobService.state(job, Job.STATE_CANCELLED, message, null);
            return ApiUtil.result(0, null, DPUtil.buildMap(
                    "job", jobId, "state", Job.STATE_CANCELLED, "message", message));
        }
        Cluster cluster = clusterService.info(job.getClusterId());
        ObjectNode content = clusterNode(cluster, job.getEngine());
        Map<String, Object> result;
        if ("flink".equals(job.getEngine())) {
            result = RpcUtil.result(flinkRpc.post("/bi/job/cancel",
                    DPUtil.buildMap("content", content, "jobId", job.getJobId())));
        } else {
            result = RpcUtil.result(sparkRpc.post("/bi/job/cancel",
                    DPUtil.buildMap("content", content, "jobId", job.getJobId())));
        }
        if (ApiUtil.succeed(result)) {
            jobService.state(job, Job.STATE_CANCELLED, null, DPUtil.stringify(result.get("data")));
        }
        return result;
    }

    /**
     * 将任务移出管控列表。远程仍活动的实例先尝试取消；已经失败的实例只需撤销
     * Deployment 的期望运行状态，后续监控和自动恢复都不再处理它。
     */
    public Map<String, Object> stop(Integer jobId) {
        Job job = jobService.info(jobId);
        if (null == job) return ApiUtil.result(404, "作业记录不存在", jobId);
        Deployment deployment = deploymentService.deployment(job);
        if (null == deployment) {
            return ApiUtil.result(1006, "该运行不属于流任务管控列表", jobId);
        }
        if (jobService.isActive(job.getState())) {
            Map<String, Object> result = cancel(jobId);
            if (!ApiUtil.succeed(result)) return result;
        } else {
            deploymentService.stop(job);
        }
        return ApiUtil.result(0, null, DPUtil.buildMap(
                "job", jobId, "deployment", deployment.getId(), "managed", false));
    }

    /**
     * 兼容旧接口：默认按历史快照恢复，显式传 latestDiagram=true 才使用当前编排。
     */
    public Map<String, Object> restart(Integer jobId, Map<?, ?> param, HttpServletRequest request, String triggerType) {
        Job job = jobService.info(jobId);
        if (null == job) return ApiUtil.result(404, "作业记录不存在", jobId);
        if (DPUtil.parseBoolean(param.get("latestDiagram"))) {
            Map<String, Object> options = new HashMap<>();
            if (null != param) {
                for (Map.Entry<?, ?> entry : param.entrySet()) {
                    options.put(DPUtil.parseString(entry.getKey()), entry.getValue());
                }
            }
            if (DPUtil.parseInt(options.get("clusterId")) < 1) options.put("clusterId", job.getClusterId());
            return run(job.getDiagramId(), options, request, triggerType);
        }
        return restore(jobId, param, request, triggerType);
    }

    /**
     * 按历史运行快照恢复。
     *
     * 编排内容、运行参数和检查点运行配置来自源 Job；目标集群可以显式覆盖。恢复会创建
     * 新的 Attempt，并记录 parentJobId，防止当前流程的后续修改悄悄改变历史任务语义。
     */
    public Map<String, Object> restore(Integer sourceJobId, Map<?, ?> param,
                                       HttpServletRequest request, String triggerType) {
        Job source = jobService.info(sourceJobId);
        if (null == source) return ApiUtil.result(404, "作业记录不存在", sourceJobId);
        JsonNode parsed = DPUtil.parseJSON(source.getContent());
        if (null == parsed || !parsed.isObject()) {
            return ApiUtil.result(1004, "历史作业缺少可恢复的编排快照", sourceJobId);
        }
        ObjectNode frame = ((ObjectNode) parsed).deepCopy();
        Map<?, ?> input = null == param ? Map.of() : param;
        // 已归属管控对象的运行始终恢复到同一 Deployment/集群，避免一次恢复生成新的管控行。
        int clusterId = null != source.getDeploymentId() && source.getDeploymentId() > 0
                ? DPUtil.parseInt(source.getClusterId()) : DPUtil.parseInt(input.get("clusterId"));
        if (clusterId < 1) clusterId = null == source.getClusterId() ? 0 : source.getClusterId();
        Cluster cluster = clusterService.info(clusterId);
        if (clusterId > 0 && null == cluster) {
            return ApiUtil.result(1005, "目标计算集群不存在或已删除", clusterId);
        }

        Diagram current = JPAUtil.findById(diagramDao, source.getDiagramId(), Diagram.class);
        Diagram diagram = new Diagram();
        diagram.setId(source.getDiagramId());
        diagram.setName(source.getName());
        diagram.setEngine(source.getEngine());
        diagram.setModel(source.getModel());
        diagram.setClusterId(clusterId);
        int resourceAmount = Math.max(0, frame.at("/resourceAmount").asInt(0));
        diagram.setResourceAmount(resourceAmount);
        diagram.setCheckpointPath(frame.at("/checkpoint/path").asText(""));
        JsonNode snapshotCheckpoint = frame.at("/checkpoint");
        if (snapshotCheckpoint.has("explicitEnabled")) {
            diagram.setCheckpointEnabled(
                    snapshotCheckpoint.path("explicitEnabled").asBoolean(false) ? 1 : 0);
        } else if (snapshotCheckpoint.has("enabled")) {
            diagram.setCheckpointEnabled(
                    snapshotCheckpoint.path("enabled").asBoolean(false) ? 1 : 0);
        } else {
            diagram.setCheckpointEnabled(
                    DPUtil.empty(snapshotCheckpoint.path("path").asText("")) ? 0 : 1);
        }
        diagram.setCheckpointMode(checkpointMode(frame.at("/checkpoint/mode").asText("")));
        diagram.setCheckpointInterval(frame.at("/checkpoint/interval").asInt(0));
        diagram.setCheckpointTimeout(checkpointInt(frame, "timeout", 600000, 1000));
        diagram.setCheckpointMinPause(checkpointInt(frame, "minPause", 0, 0));
        diagram.setCheckpointMaxConcurrent(checkpointInt(frame, "maxConcurrent", 1, 1));
        diagram.setCheckpointTolerableFailures(
                checkpointInt(frame, "tolerableFailures", 0, 0));
        diagram.setCheckpointRetention(frame.at("/checkpoint/retention").asText(""));
        diagram.setCheckpointUnaligned(frame.at("/checkpoint/unaligned").asBoolean(false) ? 1 : 0);
        diagram.setCheckpointMaxRetained(checkpointInt(frame, "maxRetained", 1, 1));
        diagram.setCheckpointIntervalDuringBacklog(
                checkpointInt(frame, "intervalDuringBacklog", 0, 0));
        writeCheckpoint(frame, diagram);
        diagram.setAutoRecover(null != current ? current.getAutoRecover() : source.getAutoRecover());
        diagram.setMaxRetry(null != current ? current.getMaxRetry() : 0);

        frame.remove("diagramUrl");
        frame.remove("debug");
        frame.remove("debugLimit");
        frame.remove("requestId");
        frame.remove("remoteName");
        frame.put("name", source.getName());
        frame.set("cluster", clusterNode(cluster, source.getEngine(), resourceAmount));
        frame.put("clusterId", clusterId);
        JsonNode data = input.containsKey("data") ? DPUtil.toJSON(input.get("data"))
                : DPUtil.parseJSON(source.getData());
        frame.set("data", null == data || data.isNull() ? DPUtil.objectNode() : data);
        String checkpointPath = DPUtil.trim(input.get("checkpointPath") == null
                ? source.getCheckpointPath() : DPUtil.parseString(input.get("checkpointPath")));
        ObjectNode recovery = frame.withObject("recovery");
        recovery.put("fromJobId", source.getId());
        if (!DPUtil.empty(checkpointPath)) {
            recovery.put("savepointPath", checkpointPath);
        }

        int uid = null == request ? 0 : rbacUid(request);
        Deployment deployment = deploymentService.find(diagram.getId(), clusterId);
        Map<String, Object> conflict = deploymentConflict(deployment);
        if (null != conflict) return conflict;
        deployment = deploymentService.prepare(diagram, cluster, uid);
        ObjectNode executionFrame = frame.deepCopy();
        String datasourceError = resolveDatasources(executionFrame);
        if (!DPUtil.empty(datasourceError)) return ApiUtil.result(1003, datasourceError, sourceJobId);
        String ontologyError = resolveOntologies(executionFrame);
        if (!DPUtil.empty(ontologyError)) return ApiUtil.result(1003, ontologyError, sourceJobId);
        String jarError = resolveJars(executionFrame, jarDebugExpire);
        if (!DPUtil.empty(jarError)) return ApiUtil.result(1003, jarError, sourceJobId);
        String excelError = resolveExcelFiles(executionFrame, excelRuntimeExpire);
        if (!DPUtil.empty(excelError)) return ApiUtil.result(1003, excelError, sourceJobId);

        int attemptNo = null == deployment
                ? Math.max(1, null == source.getAttemptNo() ? 1 : source.getAttemptNo() + 1)
                : deploymentService.nextAttempt(deployment.getId());
        Job job = jobService.create(diagram, cluster, triggerType, frame.at("/data"), frame,
                uid, null == deployment ? null : deployment.getId(), attemptNo, source.getId());
        deploymentService.bind(deployment, job);
        prepareRemoteSubmission(job, executionFrame);
        Map<String, Object> options = new HashMap<>();
        options.put("restored", true);
        options.put("sourceJobId", source.getId());
        Map<String, Object> result = submit(job, diagram, executionFrame, triggerType);
        result.putAll(options);
        return result;
    }

    private Map<String, Object> deploymentConflict(Deployment deployment) {
        if (null == deployment || null == deployment.getActiveJobId()
                || deployment.getActiveJobId() < 1) return null;
        Job active = jobService.info(deployment.getActiveJobId());
        if (null == active || !jobService.isActive(active.getState())) return null;
        return ApiUtil.result(1009,
                String.format("部署[%s]仍有活动运行 #%d（%s），请先取消或等待其结束",
                        deployment.getName(), active.getId(), active.getState()),
                active.getId());
    }

    private void prepareRemoteSubmission(Job job, ObjectNode frame) {
        if (null == job || null == frame) return;
        String suffix = "#" + job.getId();
        if (null != job.getAttemptNo()) suffix += "-" + job.getAttemptNo();
        String name = DPUtil.parseString(job.getName());
        frame.put("remoteName", name + " " + suffix);
        frame.put("submissionId", DPUtil.parseString(job.getRequestId()));
        frame.put("attemptId", job.getId());
    }

    private int rbacUid(HttpServletRequest request) {
        return null == request ? 0 : rbacService.uid(request);
    }

    public ObjectNode diagram(Integer id, ObjectNode cached) {
        if(null == id || id < 1) return null;
        String sid = String.valueOf(id);
        if (null != cached && cached.has(sid)) return (ObjectNode) cached.get(sid);
        Diagram diagram = JPAUtil.findById(diagramDao, id, Diagram.class);
        if (null == diagram || 1 != diagram.getStatus()) {
            if (null != cached) cached.replace(sid, null);
            return null;
        }
        ObjectNode result = DPUtil.objectNode();
        result.put("id", diagram.getId()).put("name", diagram.getName());
        result.put("engine", diagram.getEngine()).put("model", diagram.getModel());
        result.put("resourceAmount", null == diagram.getResourceAmount() ? 0 : Math.max(0, diagram.getResourceAmount()));
        writeCheckpoint(result, diagram);
        JsonNode content = DPUtil.parseJSON(diagram.getContent());
        if (null == content || !content.isObject()) content = DPUtil.objectNode();
        ArrayNode nodes = result.putArray("nodes");
        ArrayNode edges = result.putArray("edges");
        List<String> exportIds = new ArrayList<>();
        ObjectNode importIds = DPUtil.objectNode();
        ArrayNode jars = DPUtil.arrayNode();
        ArrayNode exports = DPUtil.arrayNode();
        Iterator<JsonNode> iterator = content.at("/cells").iterator();
        while (iterator.hasNext()) {
            JsonNode json = iterator.next();
            String shape = json.at("/shape").asText("");
            if ("flow-edge".equals(shape)) {
                String source = "dag_" + diagram.getId() + "_" + json.at("/source/cell").asText();
                String target = "dag_" + diagram.getId() + "_" + json.at("/target/cell").asText();
                if (exportIds.contains(target)) {
                    exports.add(target);
                    continue;
                }
                if (importIds.has(source)) {
                    Iterator<JsonNode> it = importIds.get(source).iterator();
                    while (it.hasNext()) {
                        edges.addObject().put("source", it.next().asText()).put("target", target);
                    }
                    continue;
                }
                edges.addObject().put("source", source).put("target", target);
                continue;
            }
            String nodeId = "dag_" + diagram.getId() + "_" + json.at("/id").asText();
            String type = json.at("/data/type").asText();
            JsonNode options = json.at("/data/options");
            if (!options.isObject()) options = DPUtil.objectNode();
            if ("GroupLayout".equals(type)) continue;
            if ("ExportConfig".equals(type)) {
                exportIds.add(nodeId);
                continue;
            }
            if ("ImportConfig".equals(type)) {
                ObjectNode sub = diagram(DPUtil.parseInt(options.at("/id").asText()), cached);
                importIds.replace(nodeId, null == sub ? DPUtil.arrayNode() : sub.at("/exports"));
                nodes.addAll((ArrayNode) sub.at("/nodes"));
                jars.addAll((ArrayNode) sub.at("/jars"));
                continue;
            }
            if ("Jar".equals(type)) {
                String jar = options.at("/jarURI").asText();
                if (!DPUtil.empty(jar)) jars.add(jar);
            }
            ObjectNode node = nodes.addObject();
            node.put("id", nodeId);
            node.put("type", type);
            String name = json.at("/data/name").asText();
            if (DPUtil.empty(name)) {
                name = String.format("data_%d_node_%d", diagram.getId(), json.at("/data/index").asInt());
            }
            node.put("name", name);
            node.put("parallelism", json.at("/data/parallelism").asInt());
            String parent = json.at("/parent").asText();
            node.put("parent", DPUtil.empty(parent) ? "" : ("dag_" + diagram.getId() + "_" + parent));
            if (type.endsWith("Source") || type.endsWith("Transform") || type.endsWith("Sink")) {
                node.put("kvConfigPrefix", json.at("/data/kvConfigPrefix").asText());
            }
            node.replace("options", options);
        }
        result.replace("exports", exports);
        result.replace("jars", jars);
        if (null != cached) cached.replace(sid, result);
        return result;
    }

    private void writeCheckpoint(ObjectNode target, Diagram diagram) {
        ObjectNode checkpoint = target.withObject("checkpoint");
        String checkpointPath = DPUtil.trim(diagram.getCheckpointPath());
        boolean explicitEnabled = null == diagram.getCheckpointEnabled()
                ? !DPUtil.empty(checkpointPath)
                : 1 == diagram.getCheckpointEnabled();
        checkpoint.put("enabled", explicitEnabled);
        checkpoint.put("explicitEnabled", explicitEnabled);
        checkpoint.put("mode", checkpointMode(diagram.getCheckpointMode()));
        checkpoint.put("path", checkpointPath);
        int interval = positive(diagram.getCheckpointInterval(), 60000, 1000);
        checkpoint.put("interval", interval);
        checkpoint.put("timeout", positive(diagram.getCheckpointTimeout(), 600000, 1000));
        int minPause = positive(diagram.getCheckpointMinPause(), 0, 0);
        int maxConcurrent = positive(diagram.getCheckpointMaxConcurrent(), 1, 1);
        if (minPause > 0) maxConcurrent = 1;
        checkpoint.put("minPause", minPause);
        checkpoint.put("maxConcurrent", maxConcurrent);
        checkpoint.put("tolerableFailures",
                positive(diagram.getCheckpointTolerableFailures(), 0, 0));
        String retention = DPUtil.trim(diagram.getCheckpointRetention());
        checkpoint.put("retention", DPUtil.empty(retention)
                ? "RETAIN_ON_CANCELLATION" : retention);
        checkpoint.put("unaligned", null != diagram.getCheckpointUnaligned()
                && 1 == diagram.getCheckpointUnaligned());
        checkpoint.put("maxRetained", positive(diagram.getCheckpointMaxRetained(), 1, 1));
        int backlogInterval = positive(
                diagram.getCheckpointIntervalDuringBacklog(), 0, 0);
        if (backlogInterval > 0 && backlogInterval < interval) backlogInterval = interval;
        checkpoint.put("intervalDuringBacklog", backlogInterval);
    }

    private int checkpointInt(JsonNode frame, String field, int fallback, int min) {
        int value = frame.at("/checkpoint/" + field).asInt(0);
        return positive(value, fallback, min);
    }

    private int positive(Integer value, int fallback, int min) {
        if (null == value) return fallback;
        return Math.max(min, value);
    }

    private String checkpointMode(String value) {
        return "AT_LEAST_ONCE".equalsIgnoreCase(DPUtil.trim(value))
                ? "AT_LEAST_ONCE" : "EXACTLY_ONCE";
    }

}
