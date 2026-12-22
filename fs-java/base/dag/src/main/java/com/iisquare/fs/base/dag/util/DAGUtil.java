package com.iisquare.fs.base.dag.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ReflectUtil;
import com.iisquare.fs.base.dag.core.DAGNode;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

public class DAGUtil {

    public static JsonNode withArg(JsonNode json, String arg) {
        if (DPUtil.empty(arg)) return json;
        ObjectNode result =  DPUtil.objectNode();
        result.replace(arg, json);
        return result;
    }

    public static ObjectNode mergeConfig(JsonNode... configs) {
        ObjectNode result = DPUtil.objectNode();
        for (JsonNode config : configs) {
            if (config.isObject()) {
                result.setAll((ObjectNode) config);
                continue;
            }
            int index = 0;
            Iterator<JsonNode> iterator = config.elements();
            while (iterator.hasNext()) {
                result.replace(String.valueOf(index++), iterator.next());
            }
        }
        return result;
    }

    public static JsonNode formatOptions(JsonNode options, JsonNode config) {
        if (options.isObject() || options.isArray()) {
            Iterator<Map.Entry<String, JsonNode>> iterator = options.fields();
            while (iterator.hasNext()) {
                Map.Entry<String, JsonNode> entry = iterator.next();
                JsonNode result = formatOptions(entry.getValue(), config);
                if (options.isObject()) {
                    ((ObjectNode) options).replace(entry.getKey(), result);
                } else {
                    ((ArrayNode) options).set(Integer.valueOf(entry.getKey()), result);
                }
            }
            return options;
        }
        if (!options.isTextual()) return options;
        String text = options.asText();
        if (DPUtil.empty(text)) return options;
        List<String> list = DPUtil.matcher("#\\{.*?\\}", text, false);
        for (String item : list) {
            String path = item.substring(2, item.length() - 1);
            JsonNode value = DPUtil.value(config, path);
            text = text.replace(item, value.asText());
        }
        return DPUtil.toJSON(text);
    }

    /**
     * 扫描指定包下的节点实现，键为节点类型（类名去掉 Node 后缀）
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Class<? extends DAGNode<?>>> scanNodes(String... packages) throws ClassNotFoundException {
        return scanNodes(Thread.currentThread().getContextClassLoader(), packages);
    }

    /**
     * 使用指定类加载器扫描节点。Spark 作业 JAR 由 user classloader 加载，
     * 不能依赖驱动线程的上下文类加载器或框架类加载器。
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Class<? extends DAGNode<?>>> scanNodes(
            ClassLoader loader, String... packages) throws ClassNotFoundException {
        Map<String, Class<? extends DAGNode<?>>> nodes = new LinkedHashMap<>();
        for (String pkg : packages) {
            List<String> list = ReflectUtil.getClassName(pkg, true, loader);
            for (String item : list) {
                Class<?> cls = loadClass(item, loader);
                if (!DAGNode.class.isAssignableFrom(cls)) continue;
                String name = cls.getSimpleName();
                if (!name.endsWith("Node")) continue;
                // 泛型擦除：节点输出类型由各节点自行声明，此处仅注册其类型
                nodes.put(name.substring(0, name.length() - 4), (Class<? extends DAGNode<?>>) cls);
            }
        }
        return nodes;
    }

    /**
     * Spark 的作业 JAR 通常由 user classloader 加载，而框架依赖可能由父类加载器加载。
     * 优先使用线程上下文类加载器，确保扫描到的节点类能够从作业 JAR 中加载。
     */
    private static Class<?> loadClass(String className, ClassLoader loader) throws ClassNotFoundException {
        if (null != loader) {
            try {
                return Class.forName(className, true, loader);
            } catch (ClassNotFoundException ignored) {
                // 回退到上下文或框架类加载器，兼容普通 JVM 与 IDE 运行。
            }
        }
        ClassLoader contextLoader = Thread.currentThread().getContextClassLoader();
        if (null != contextLoader && contextLoader != loader) {
            try {
                return Class.forName(className, true, contextLoader);
            } catch (ClassNotFoundException ignored) {
                // 继续回退到框架类加载器。
            }
        }
        return Class.forName(className);
    }

    private static final String EXPORT_FORMAT = "fs-bi-diagram";
    private static final int EXPORT_VERSION = 1;

    /**
     * 从本地导出文件加载 BI 计算编排。
     *
     * 只接受 /bi/diagram/model 导出的 {@code fs-bi-diagram} 文件，
     * 并把界面画布格式转换为计算引擎使用的 nodes/edges 执行格式。
     */
    public static JsonNode loadDiagram(String uri) throws IOException {
        return loadDiagramFromFile(uri);
    }

    public static ObjectNode loadDiagramFromFile(String uri) throws IOException {
        if (DPUtil.empty(uri)) throw new IllegalArgumentException("编排文件地址不能为空");
        URI parsed;
        try {
            parsed = URI.create(uri.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("编排文件地址不是有效的 file URI：" + uri, e);
        }
        if (!"file".equalsIgnoreCase(parsed.getScheme())) {
            throw new IllegalArgumentException("仅支持加载本地 file:// 编排文件：" + uri);
        }
        Path path;
        try {
            path = Paths.get(parsed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("无法解析本地编排文件地址：" + uri, e);
        }
        String content;
        try {
            content = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IOException("读取编排文件失败：" + path, e);
        }
        if (!content.isEmpty() && content.charAt(0) == '\uFEFF') content = content.substring(1);
        JsonNode json = DPUtil.parseJSON(content);
        if (null == json || !json.isObject()) {
            throw new IllegalArgumentException("编排文件不是有效的JSON对象：" + path);
        }
        return convertExport((ObjectNode) json, path);
    }

    /**
     * 将导出快照转换为 DAGRunner 所需的执行结构。
     */
    private static ObjectNode convertExport(ObjectNode snapshot, Path source) {
        String format = snapshot.path("format").asText("");
        if (!EXPORT_FORMAT.equals(format)) {
            throw new IllegalArgumentException("编排文件格式不受支持：" + source
                    + "，需要 /bi/diagram/model 导出的 " + EXPORT_FORMAT + " 文件");
        }
        int version = snapshot.path("version").asInt(0);
        if (version != EXPORT_VERSION) {
            throw new IllegalArgumentException("编排文件版本不受支持：" + source
                    + "，当前支持 version=" + EXPORT_VERSION + "，实际 version=" + version);
        }
        JsonNode content = snapshot.get("content");
        if (null != content && content.isTextual()) {
            content = DPUtil.parseJSON(content.asText());
        }
        if (null == content || !content.isObject() || !content.path("cells").isArray()) {
            throw new IllegalArgumentException("编排文件缺少画布内容 content.cells：" + source);
        }

        ObjectNode diagram = DPUtil.objectNode();
        diagram.put("name", snapshot.path("name").asText(""));
        diagram.put("engine", snapshot.path("engine").asText(""));
        diagram.put("model", snapshot.path("model").asText(""));
        diagram.put("resourceAmount", Math.max(0, snapshot.path("resourceAmount").asInt(1)));
        writeCheckpoint(diagram, snapshot);
        convertCells(diagram, content.path("cells"));
        return diagram;
    }

    private static void convertCells(ObjectNode diagram, JsonNode cells) {
        ArrayNode nodes = diagram.putArray("nodes");
        ArrayNode edges = diagram.putArray("edges");
        ArrayNode jars = diagram.putArray("jars");
        ArrayNode exports = diagram.putArray("exports");
        List<JsonNode> edgeCells = new ArrayList<>();
        Set<String> nodeIds = new LinkedHashSet<>();
        Set<String> exportIds = new HashSet<>();

        for (JsonNode cell : cells) {
            if (!cell.isObject()) continue;
            String shape = cell.path("shape").asText("");
            if ("flow-edge".equals(shape)) {
                edgeCells.add(cell);
                continue;
            }
            String id = cell.path("id").asText("");
            if (id.isBlank()) {
                throw new IllegalArgumentException("编排节点缺少id");
            }
            if (nodeIds.contains(id) || exportIds.contains(id)) {
                throw new IllegalArgumentException("编排节点id重复：" + id);
            }
            JsonNode data = cell.path("data");
            String type = data.path("type").asText("");
            if (type.isBlank()) {
                throw new IllegalArgumentException("编排节点缺少data.type：" + id);
            }
            if ("GroupLayout".equals(type)) continue;
            if ("ExportConfig".equals(type)) {
                exportIds.add(id);
                continue;
            }
            if ("ImportConfig".equals(type)) {
                throw new IllegalArgumentException("本地调试不支持引用其他编排的子流程节点：" + id);
            }
            nodeIds.add(id);
            JsonNode options = data.path("options");
            ObjectNode node = nodes.addObject();
            node.put("id", id);
            node.put("type", type);
            String name = data.path("name").asText("");
            node.put("name", name.isBlank() ? id : name);
            node.put("parallelism", data.path("parallelism").asInt(0));
            node.put("parent", cell.path("parent").asText(""));
            if (type.endsWith("Source") || type.endsWith("Transform") || type.endsWith("Sink")) {
                node.put("kvConfigPrefix", data.path("kvConfigPrefix").asText(""));
            }
            node.set("options", options.isObject() ? options.deepCopy() : DPUtil.objectNode());
            if ("Jar".equals(type)) {
                String jarURI = options.path("jarURI").asText("");
                if (!jarURI.isBlank()) jars.add(jarURI);
            }
        }

        for (JsonNode cell : edgeCells) {
            String source = cell.path("source").path("cell").asText("");
            String target = cell.path("target").path("cell").asText("");
            if (source.isBlank() || target.isBlank()) {
                throw new IllegalArgumentException("连线缺少起点或终点：" + cell.path("id").asText(""));
            }
            if (exportIds.contains(source) || exportIds.contains(target)) {
                if (exportIds.contains(target)) exports.add(target);
                continue;
            }
            if (!nodeIds.contains(source) || !nodeIds.contains(target)) {
                throw new IllegalArgumentException("连线引用了不存在的节点：" + source + " -> " + target);
            }
            edges.addObject().put("source", source).put("target", target);
        }
    }

    /**
     * 将导出文件中的扁平检查点字段还原为 FlinkApplication 使用的嵌套配置。
     */
    private static void writeCheckpoint(ObjectNode diagram, ObjectNode snapshot) {
        ObjectNode checkpoint = diagram.putObject("checkpoint");
        String path = snapshot.path("checkpointPath").asText("").trim();
        boolean enabled = snapshot.has("checkpointEnabled")
                ? truthy(snapshot.get("checkpointEnabled")) : !path.isBlank();
        checkpoint.put("enabled", enabled);
        checkpoint.put("explicitEnabled", enabled);
        checkpoint.put("mode", "AT_LEAST_ONCE".equalsIgnoreCase(snapshot.path("checkpointMode").asText(""))
                ? "AT_LEAST_ONCE" : "EXACTLY_ONCE");
        checkpoint.put("path", path);
        int interval = checkpointInt(snapshot, "checkpointInterval", 60000, 1000);
        checkpoint.put("interval", interval);
        checkpoint.put("timeout", checkpointInt(snapshot, "checkpointTimeout", 600000, 1000));
        int minPause = checkpointInt(snapshot, "checkpointMinPause", 0, 0);
        int maxConcurrent = minPause > 0
                ? 1 : checkpointInt(snapshot, "checkpointMaxConcurrent", 1, 1);
        checkpoint.put("minPause", minPause);
        checkpoint.put("maxConcurrent", maxConcurrent);
        checkpoint.put("tolerableFailures",
                checkpointInt(snapshot, "checkpointTolerableFailures", 0, 0));
        String retention = snapshot.path("checkpointRetention").asText("").trim();
        checkpoint.put("retention", retention.isBlank() ? "RETAIN_ON_CANCELLATION" : retention);
        checkpoint.put("unaligned", truthy(snapshot.get("checkpointUnaligned")));
        checkpoint.put("maxRetained", checkpointInt(snapshot, "checkpointMaxRetained", 1, 1));
        int backlogInterval = checkpointInt(
                snapshot, "checkpointIntervalDuringBacklog", 0, 0);
        if (backlogInterval > 0 && backlogInterval < interval) backlogInterval = interval;
        checkpoint.put("intervalDuringBacklog", backlogInterval);
    }

    private static int checkpointInt(ObjectNode snapshot, String field, int fallback, int min) {
        JsonNode value = snapshot.get(field);
        if (null == value || value.isNull()) return fallback;
        return Math.max(min, value.asInt(fallback));
    }

    private static boolean truthy(JsonNode value) {
        if (null == value || value.isNull()) return false;
        if (value.isBoolean()) return value.asBoolean();
        if (value.isNumber()) return value.asInt() != 0;
        String text = value.asText("").trim();
        return "1".equals(text) || "true".equalsIgnoreCase(text);
    }

}
