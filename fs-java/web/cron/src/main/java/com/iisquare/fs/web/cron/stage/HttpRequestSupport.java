package com.iisquare.fs.web.cron.stage;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpDelete;
import org.apache.http.client.methods.HttpEntityEnclosingRequestBase;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpHead;
import org.apache.http.client.methods.HttpPatch;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.methods.HttpRequestBase;
import org.apache.http.conn.ssl.NoopHostnameVerifier;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.ssl.SSLContexts;
import org.apache.http.util.EntityUtils;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 定时任务 HTTP 请求执行器，供 API 配置节点与 HTTP 基础任务共用。
 */
final class HttpRequestSupport {

    private HttpRequestSupport() {
    }

    static final class Response {
        final int status;
        final String body;
        final Map<String, String> headers;

        Response(int status, String body, Map<String, String> headers) {
            this.status = status;
            this.body = null == body ? "" : body;
            this.headers = headers;
        }
    }

    static Response execute(JsonNode options) throws Exception {
        String method = options.at("/method").asText("GET").trim().toUpperCase(Locale.ROOT);
        String url = options.at("/url").asText().trim();
        JsonNode body = options.path("body");
        String bodyType = body.path("type").asText("none");
        String bodyContent = body.path("content").asText("");
        JsonNode form = body.path("form");
        // GET/HEAD 不发送请求体，键值参数按查询参数拼接到地址，便于同一套表单配置复用
        if (("GET".equals(method) || "HEAD".equals(method)) && isFormBody(bodyType)) {
            url = appendQueryString(url, form);
        }

        int timeout = Math.max(1, options.path("timeout").asInt(30)) * 1000;
        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectTimeout(timeout)
                .setSocketTimeout(timeout)
                .setConnectionRequestTimeout(timeout)
                .build();
        HttpRequestBase request;
        HttpEntity entity = buildEntity(bodyType, form, bodyContent);
        switch (method) {
            case "POST":
                request = new HttpPost(url);
                break;
            case "PUT":
                request = new HttpPut(url);
                break;
            case "PATCH":
                request = new HttpPatch(url);
                break;
            case "DELETE":
                request = null == entity ? new HttpDelete(url) : new HttpDeleteWithBody(url);
                break;
            case "HEAD":
                request = new HttpHead(url);
                break;
            case "GET":
                request = new HttpGet(url);
                break;
            default:
                throw new IllegalArgumentException("不支持的请求方法：" + method);
        }
        request.setConfig(requestConfig);
        if (null != entity && request instanceof HttpEntityEnclosingRequestBase) {
            ((HttpEntityEnclosingRequestBase) request).setEntity(entity);
        }
        JsonNode headers = options.path("headers");
        if (headers.isObject()) {
            for (Map.Entry<String, JsonNode> entry : headers.properties()) {
                if (!DPUtil.empty(entry.getKey())) {
                    request.setHeader(entry.getKey(), entry.getValue().asText(""));
                }
            }
        }

        HttpClientBuilder clientBuilder = HttpClients.custom();
        if (!options.path("sslVerify").asBoolean(true)) {
            // SSL 校验关闭时允许访问自签名或证书链不完整的内网接口
            SSLContext sslContext = SSLContexts.custom()
                    .loadTrustMaterial(null, (chain, authType) -> true)
                    .build();
            clientBuilder.setSSLContext(sslContext).setSSLHostnameVerifier(NoopHostnameVerifier.INSTANCE);
        }
        try (CloseableHttpClient client = clientBuilder.build();
             CloseableHttpResponse response = client.execute(request)) {
            int status = response.getStatusLine().getStatusCode();
            String result = null == response.getEntity()
                    ? ""
                    : EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);
            Map<String, String> responseHeaders = new LinkedHashMap<>();
            for (Header header : response.getAllHeaders()) {
                responseHeaders.merge(header.getName(), header.getValue(),
                        (current, value) -> current + ", " + value);
            }
            return new Response(status, result, responseHeaders);
        }
    }

    private static boolean isFormBody(String bodyType) {
        return "form-data".equals(bodyType) || "x-www-form-urlencoded".equals(bodyType);
    }

    private static String appendQueryString(String url, JsonNode form) throws Exception {
        String query = buildQueryString(form);
        if (DPUtil.empty(query)) return url;
        return url + (url.contains("?") ? "&" : "?") + query;
    }

    private static String buildQueryString(JsonNode form) throws Exception {
        List<String> items = new ArrayList<>();
        if (null != form && form.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> iterator = form.fields();
            while (iterator.hasNext()) {
                Map.Entry<String, JsonNode> entry = iterator.next();
                if (DPUtil.empty(entry.getKey())) continue;
                items.add(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8.name())
                        + "=" + URLEncoder.encode(entry.getValue().asText(""), StandardCharsets.UTF_8.name()));
            }
        }
        return DPUtil.implode("&", items);
    }

    private static HttpEntity buildEntity(String bodyType, JsonNode form, String content) throws Exception {
        switch (bodyType) {
            case "form-data": {
                String boundary = "----fs-cron-" + UUID.randomUUID().toString().replace("-", "");
                StringBuilder body = new StringBuilder();
                if (null != form && form.isObject()) {
                    for (Map.Entry<String, JsonNode> entry : form.properties()) {
                        if (DPUtil.empty(entry.getKey())) continue;
                        body.append("--").append(boundary).append("\r\n");
                        body.append("Content-Disposition: form-data; name=\"")
                                .append(entry.getKey().replace("\"", "%22")).append("\"\r\n\r\n");
                        body.append(entry.getValue().asText("")).append("\r\n");
                    }
                }
                body.append("--").append(boundary).append("--\r\n");
                StringEntity entity = new StringEntity(body.toString(), StandardCharsets.UTF_8);
                entity.setContentType("multipart/form-data; boundary=" + boundary);
                return entity;
            }
            case "x-www-form-urlencoded": {
                StringEntity entity = new StringEntity(buildQueryString(form), StandardCharsets.UTF_8);
                entity.setContentType("application/x-www-form-urlencoded; charset=UTF-8");
                return entity;
            }
            case "json": {
                StringEntity entity = new StringEntity(content, StandardCharsets.UTF_8);
                entity.setContentType("application/json; charset=UTF-8");
                return entity;
            }
            case "raw": {
                StringEntity entity = new StringEntity(content, StandardCharsets.UTF_8);
                entity.setContentType("text/plain; charset=UTF-8");
                return entity;
            }
            default:
                return null;
        }
    }

    /**
     * Apache HttpClient 的 HttpDelete 默认不承载请求体，这里为 DELETE 请求补充可发送内容的能力。
     */
    private static class HttpDeleteWithBody extends HttpEntityEnclosingRequestBase {
        private HttpDeleteWithBody(String url) {
            setURI(URI.create(url));
        }

        @Override
        public String getMethod() {
            return "DELETE";
        }
    }
}
