package com.iisquare.fs.base.dag.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;

/**
 * BI DAG 远端 HTTP 请求公共实现。
 *
 * 配置节点、HTTP 读取节点和 HTTP 写入节点共用同一套参数结构：
 * method、url、params、headers、body、timeout、sslVerify，以及响应校验字段。
 */
public final class DAGHttpUtil {

    private static final HttpClient SECURE_CLIENT = defaultClient().build();
    private static volatile HttpClient insecureClient;

    private DAGHttpUtil() {
    }

    public static final class Response {
        private final int status;
        private final String body;
        private final ObjectNode headers;
        private final String requestUrl;

        private Response(int status, String body, ObjectNode headers, String requestUrl) {
            this.status = status;
            this.body = null == body ? "" : body;
            this.headers = null == headers ? DPUtil.objectNode() : headers;
            this.requestUrl = null == requestUrl ? "" : requestUrl;
        }

        public int status() {
            return status;
        }

        public String body() {
            return body;
        }

        public ObjectNode headers() {
            return headers;
        }

        public String requestUrl() {
            return requestUrl;
        }

        public JsonNode json() {
            return DPUtil.parseJSON(body);
        }
    }

    public static Response execute(JsonNode options) throws Exception {
        String method = text(options, "method", "GET").toUpperCase(Locale.ROOT);
        String url = buildUrl(text(options, "url", ""), options.get("params"));
        if (url.isBlank()) throw new IllegalArgumentException("HTTP 请求地址不能为空");
        int timeout = Math.max(1, Math.min(600, options.at("/timeout").asInt(30)));
        Map<String, String> headers = stringMap(options.get("headers"));
        byte[] payload = payload(options.get("body"), headers);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(timeout));
        headers.forEach(builder::header);
        HttpRequest.BodyPublisher publisher = null == payload
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(payload);
        switch (method) {
            case "GET":
                builder.GET();
                break;
            case "HEAD":
                builder.method("HEAD", HttpRequest.BodyPublishers.noBody());
                break;
            default:
                builder.method(method, publisher);
                break;
        }
        HttpClient httpClient = client(options.at("/sslVerify").asBoolean(true));
        HttpResponse<byte[]> response = httpClient.send(
                builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        ObjectNode responseHeaders = DPUtil.objectNode();
        response.headers().map().forEach((key, values) -> {
            if (null != key && null != values) {
                responseHeaders.put(key, DPUtil.implode(", ", values));
            }
        });
        return new Response(response.statusCode(), decode(response, payloadCharset(responseHeaders)),
                responseHeaders, url);
    }

    /**
     * 校验 HTTP 状态、业务状态字段，并按 dataField 提取数据。
     *
     * requireJson=false 用于写入接口：未配置响应字段时允许返回空响应或普通文本。
     */
    public static JsonNode responseData(JsonNode options, Response response, boolean requireJson) {
        if (response.status() < 200 || response.status() >= 400) {
            throw new IllegalStateException("HTTP " + response.status() + "：" + response.body());
        }
        String checkField = text(options, "checkField", "");
        String checkValue = options.has("checkmodel")
                ? text(options, "checkmodel", "") : text(options, "checkValue", "");
        String dataField = text(options, "dataField", "");
        if (!requireJson && checkField.isBlank() && dataField.isBlank()) {
            return DPUtil.objectNode()
                    .put("status", response.status())
                    .put("body", response.body());
        }
        JsonNode json = response.json();
        if (null == json) {
            throw new IllegalStateException("响应不是有效 JSON：" + response.body());
        }
        if (!checkField.isBlank()) {
            JsonNode actual = resolve(json, checkField);
            if (!checkValue.equals(actual.asText(""))) {
                throw new IllegalStateException("接口响应校验失败：" + DPUtil.stringify(json));
            }
        }
        if (dataField.isBlank()) return json;
        JsonNode data = resolve(json, dataField);
        if (null == data || data.isMissingNode()) {
            throw new IllegalStateException("响应数据字段不存在：" + dataField);
        }
        return data;
    }

    public static JsonNode responseData(JsonNode options, Response response) {
        return responseData(options, response, true);
    }

    /**
     * 将响应数据统一成记录数组。对象作为单条记录，数组逐项展开，标量包装为 value。
     */
    public static List<JsonNode> records(JsonNode data) {
        List<JsonNode> records = new ArrayList<>();
        if (null == data || data.isNull() || data.isMissingNode()) return records;
        if (data.isArray()) {
            for (JsonNode item : data) {
                if (null == item || item.isNull()) continue;
                records.add(item.isObject() ? item : wrapValue(item));
            }
            return records;
        }
        records.add(data.isObject() ? data : wrapValue(data));
        return records;
    }

    /**
     * 写入节点使用上游数据作为 JSON 请求体，静态 headers/params 继续保留。
     */
    public static ObjectNode withJsonPayload(JsonNode options, JsonNode payload) {
        ObjectNode request = options instanceof ObjectNode object
                ? object.deepCopy() : DPUtil.objectNode();
        ObjectNode body = request.withObject("body");
        body.put("type", "json");
        body.put("content", DPUtil.stringify(payload));
        return request;
    }

    public static JsonNode resolve(JsonNode root, String path) {
        if (null == root) return null;
        String target = null == path ? "" : path.trim();
        if (target.isBlank()) return root;
        if (target.startsWith("$")) target = target.substring(1);
        if (target.startsWith(".")) target = target.substring(1);
        if (target.startsWith("/")) return root.at(target);
        target = target.replace("[", ".").replace("]", "");
        return DPUtil.value(root, target);
    }

    public static int limit(JsonNode options, int fallback) {
        int value = options.at("/limit").asInt(fallback);
        return Math.max(0, Math.min(value, 1000000));
    }

    private static String buildUrl(String url, JsonNode params) {
        String target = null == url ? "" : url.trim();
        int fragment = target.indexOf('#');
        // URL 片段不会发送给服务端，Java HttpClient 也不接受带 fragment 的请求 URI。
        String address = fragment >= 0 ? target.substring(0, fragment) : target;
        if (null == params || !params.isObject()) return address;
        List<String> query = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> iterator = params.fields();
        while (iterator.hasNext()) {
            Map.Entry<String, JsonNode> entry = iterator.next();
            addQuery(query, entry.getKey(), entry.getValue());
        }
        if (query.isEmpty()) return address;
        String separator = !address.contains("?") ? "?"
                : (address.endsWith("?") || address.endsWith("&") ? "" : "&");
        return address + separator + DPUtil.implode("&", query);
    }

    private static void addQuery(List<String> query, String key, JsonNode value) {
        if (value != null && value.isArray()) {
            for (JsonNode item : value) addQuery(query, key, item);
            return;
        }
        if (null == value || value.isNull()) return;
        String encodedKey = encode(key);
        String encodedValue = encode(value.asText(""));
        query.add(encodedKey + "=" + encodedValue);
    }

    private static byte[] payload(JsonNode body, Map<String, String> headers) {
        if (null == body || !body.isObject()) return null;
        String type = body.at("/type").asText("none").toLowerCase(Locale.ROOT);
        if ("none".equals(type) || type.isBlank()) return null;
        if ("form-data".equals(type)) {
            String boundary = "----fs" + UUID.randomUUID().toString().replace("-", "");
            StringBuilder content = new StringBuilder();
            JsonNode form = body.get("form");
            if (null != form && form.isObject()) {
                form.fields().forEachRemaining(entry -> content
                        .append("--").append(boundary).append("\r\n")
                        .append("Content-Disposition: form-data; name=\"")
                        .append(entry.getKey()).append("\"\r\n\r\n")
                        .append(entry.getValue().asText("")).append("\r\n"));
            }
            content.append("--").append(boundary).append("--\r\n");
            putHeaderIfAbsent(headers, "Content-Type",
                    "multipart/form-data; boundary=" + boundary);
            return content.toString().getBytes(StandardCharsets.UTF_8);
        }
        if ("x-www-form-urlencoded".equals(type)) {
            List<String> items = new ArrayList<>();
            JsonNode form = body.get("form");
            if (null != form && form.isObject()) {
                form.fields().forEachRemaining(entry -> items.add(
                        encode(entry.getKey()) + "=" + encode(entry.getValue().asText(""))));
            }
            putHeaderIfAbsent(headers, "Content-Type",
                    "application/x-www-form-urlencoded;charset=UTF-8");
            return DPUtil.implode("&", items).getBytes(StandardCharsets.UTF_8);
        }
        String content = body.at("/content").asText("");
        if ("json".equals(type)) {
            putHeaderIfAbsent(headers, "Content-Type", "application/json;charset=UTF-8");
        } else if ("xml".equals(type)) {
            putHeaderIfAbsent(headers, "Content-Type", "application/xml;charset=UTF-8");
        } else if ("raw".equals(type)) {
            putHeaderIfAbsent(headers, "Content-Type", "text/plain;charset=UTF-8");
        }
        return content.getBytes(StandardCharsets.UTF_8);
    }

    private static HttpClient.Builder defaultClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .followRedirects(HttpClient.Redirect.NORMAL);
    }

    private static HttpClient client(boolean sslVerify) throws Exception {
        if (sslVerify) return SECURE_CLIENT;
        if (null == insecureClient) {
            synchronized (DAGHttpUtil.class) {
                if (null == insecureClient) {
                    SSLContext sslContext = SSLContext.getInstance("TLS");
                    sslContext.init(null, new TrustManager[]{new TrustAllManager()}, new SecureRandom());
                    SSLParameters parameters = new SSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("");
                    insecureClient = defaultClient()
                            .sslContext(sslContext)
                            .sslParameters(parameters)
                            .build();
                }
            }
        }
        return insecureClient;
    }

    private static String decode(HttpResponse<byte[]> response, String charset) {
        try {
            return new String(response.body(), charset);
        } catch (Exception e) {
            return new String(response.body(), StandardCharsets.UTF_8);
        }
    }

    private static String payloadCharset(ObjectNode headers) {
        Iterator<Map.Entry<String, JsonNode>> iterator = headers.fields();
        while (iterator.hasNext()) {
            Map.Entry<String, JsonNode> entry = iterator.next();
            if (!"content-type".equalsIgnoreCase(entry.getKey())) continue;
            String value = entry.getValue().asText("");
            for (String part : value.split(";")) {
                String item = part.trim();
                if (item.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                    String charset = item.substring("charset=".length()).trim().replace("\"", "");
                    if (!charset.isBlank()) return charset;
                }
            }
        }
        return StandardCharsets.UTF_8.name();
    }

    private static Map<String, String> stringMap(JsonNode json) {
        Map<String, String> result = new LinkedHashMap<>();
        if (null == json || !json.isObject()) return result;
        json.fields().forEachRemaining(entry -> {
            if (null != entry.getValue() && !entry.getValue().isNull()) {
                result.put(entry.getKey(), entry.getValue().asText(""));
            }
        });
        return result;
    }

    private static void putHeaderIfAbsent(Map<String, String> headers, String name, String value) {
        boolean exists = headers.keySet().stream().anyMatch(key -> key.equalsIgnoreCase(name));
        if (!exists) headers.put(name, value);
    }

    private static String encode(String value) {
        return URLEncoder.encode(null == value ? "" : value, StandardCharsets.UTF_8);
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode value = null == node ? null : node.get(field);
        return null == value || value.isNull() ? fallback : value.asText(fallback);
    }

    private static ObjectNode wrapValue(JsonNode value) {
        return DPUtil.objectNode().set("value", value);
    }

    private static final class TrustAllManager implements X509TrustManager {
        @Override
        public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) {
        }

        @Override
        public java.security.cert.X509Certificate[] getAcceptedIssuers() {
            return new java.security.cert.X509Certificate[0];
        }
    }
}
