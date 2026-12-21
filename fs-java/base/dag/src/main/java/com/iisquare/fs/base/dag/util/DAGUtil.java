package com.iisquare.fs.base.dag.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.FileUtil;
import com.iisquare.fs.base.core.util.ReflectUtil;
import com.iisquare.fs.base.dag.core.DAGNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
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

    public static String loadFromUrl(String url) throws IOException {
        InputStream inputStream = null;
        InputStreamReader inputReader = null;
        BufferedReader bufferReader = null;
        String output = "";
        try {
            inputStream = new URL(url).openStream();
            inputReader = new InputStreamReader(inputStream);
            bufferReader = new BufferedReader(inputReader);
            StringBuilder sb = new StringBuilder();
            String text;
            while ((text = bufferReader.readLine()) != null) {
                sb.append(text);
            }
            output = sb.toString();
        } catch (IOException ioException) {
            throw ioException;
        } finally {
            FileUtil.close(bufferReader, inputReader, inputStream);
        }
        return output;
    }

    public static JsonNode loadDiagramFromUrl(String url) throws IOException {
        String result = loadFromUrl(url);
        JsonNode json = DPUtil.parseJSON(result);
        if (null == json) throw new RuntimeException("无法解析JSON配置：" + result);
        if (0 != json.at("/code").asInt(-1)) {
            throw new RuntimeException("配置状态异常：" + DPUtil.stringify(json));
        }
        return json.at("/data");
    }

    public static JsonNode loadDiagramFromFile(String url) throws IOException {
        url = url.replaceFirst("file://", "");
        JsonNode json = DPUtil.parseJSON(FileUtil.getContent(url));
        if (null == json) throw new RuntimeException("无法解析JSON配置：" + url);
        return json.at("/data");
    }

    public static JsonNode loadDiagram(String uri) throws IOException {
        if(uri.startsWith("http")) return loadDiagramFromUrl(uri);
        if(uri.startsWith("file")) return loadDiagramFromFile(uri);
        if (uri.matches("^([A-Za-z0-9+/]{4})*([A-Za-z0-9+/]{4}|[A-Za-z0-9+/]{3}=|[A-Za-z0-9+/]{2}==)$")) {
            uri = new String(Base64.getDecoder().decode(uri));
        }
        return DPUtil.parseJSON(uri);
    }

}
