package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

@Service
public class SandboxControlClient {

    private final SandboxProperties properties;
    private final HttpClient client;
    @Autowired(required = false)
    DefaultRbacService rbacService;

    public SandboxControlClient(SandboxProperties properties) {
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1, properties.getConnectTimeout())))
                .build();
    }

    public JsonNode ensure(int uid, ArrayNode skills) {
        requireEnabled();
        ObjectNode body = DPUtil.objectNode();
        body.put("uid", uid);
        putUserAccessToken(body);
        body.set("skills", null == skills ? DPUtil.arrayNode() : skills);
        body.put("manageSkills", true);
        return request("POST", "/v1/instances/ensure", body, "application/json");
    }

    /** 后端安装共享技能：把固定版本写入全局共享卷，不创建用户实例。 */
    public JsonNode install(ArrayNode skills) {
        requireEnabled();
        ObjectNode body = DPUtil.objectNode();
        body.set("skills", null == skills ? DPUtil.arrayNode() : skills);
        return request("POST", "/v1/skills/install", body, "application/json");
    }

    public JsonNode restart(int uid, ArrayNode skills) {
        requireEnabled();
        ObjectNode body = DPUtil.objectNode();
        body.put("uid", uid);
        putUserAccessToken(body);
        body.set("skills", null == skills ? DPUtil.arrayNode() : skills);
        body.put("manageSkills", true);
        return request("POST", "/v1/instances/restart", body, "application/json");
    }

    public JsonNode ensureWorkspace(int uid) {
        requireEnabled();
        ObjectNode body = DPUtil.objectNode();
        body.put("uid", uid);
        putUserAccessToken(body);
        body.set("skills", DPUtil.arrayNode());
        body.put("manageSkills", false);
        return request("POST", "/v1/instances/ensure", body, "application/json");
    }

    public JsonNode exec(int uid, ObjectNode request) {
        return request("POST", instancePath(uid, "/v1/exec"), request, "application/json");
    }

    public JsonNode listSkills(int uid) {
        return request("GET", instancePath(uid, "/v1/skills"), null, null);
    }

    public JsonNode readSkill(int uid, ObjectNode request) {
        return request("POST", instancePath(uid, "/v1/skills/read"), request, "application/json");
    }

    public JsonNode skillFiles(int uid, ObjectNode request) {
        return request("POST", instancePath(uid, "/v1/skills/files"), request, "application/json");
    }

    public JsonNode invokeSkill(int uid, ObjectNode request) {
        return request("POST", instancePath(uid, "/v1/skills/invoke"), request, "application/json");
    }

    public JsonNode sharedFileList(String path) {
        ObjectNode body = DPUtil.objectNode();
        body.put("path", DPUtil.parseString(path));
        return request("POST", "/v1/skills/files/list", body, "application/json");
    }

    public JsonNode sharedFileMkdir(String path) {
        ObjectNode body = DPUtil.objectNode();
        body.put("path", DPUtil.parseString(path));
        return request("POST", "/v1/skills/files/mkdir", body, "application/json");
    }

    public JsonNode sharedFileDelete(String path) {
        ObjectNode body = DPUtil.objectNode();
        body.put("path", DPUtil.parseString(path));
        return request("POST", "/v1/skills/files/delete", body, "application/json");
    }

    public JsonNode sharedFileTransfer(String action, String from, String to, boolean overwrite) {
        ObjectNode body = DPUtil.objectNode();
        body.put("from", DPUtil.parseString(from));
        body.put("to", DPUtil.parseString(to));
        body.put("overwrite", overwrite);
        return request("POST", "/v1/skills/files/" + action, body, "application/json");
    }

    public JsonNode sharedFileUsage() {
        return request("GET", "/v1/skills/files/usage", null, null);
    }

    public JsonNode sharedFileUpload(String path, MultipartFile file) throws IOException {
        String boundary = "----fs-shared-skills-" + UUID.randomUUID();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        String filename = null == file.getOriginalFilename() ? "upload.bin" : file.getOriginalFilename();
        String contentType = null == file.getContentType() ? "application/octet-stream" : file.getContentType();
        output.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" +
                filename.replace("\"", "_") + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        file.getInputStream().transferTo(output);
        output.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        String url = controlUrl() + "/v1/skills/files/upload?path=" +
                URLEncoder.encode(DPUtil.parseString(path), StandardCharsets.UTF_8);
        HttpRequest request = baseRequest(url)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(output.toByteArray()))
                .build();
        return send(request);
    }

    public SandboxDownload sharedFileDownload(String path, boolean directory)
            throws IOException, InterruptedException {
        String endpoint = directory ? "/v1/skills/files/downloadDirectory" : "/v1/skills/files/download";
        String url = controlUrl() + endpoint + "?path=" +
                URLEncoder.encode(DPUtil.parseString(path), StandardCharsets.UTF_8);
        HttpRequest request = baseRequest(url).GET().build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String message;
            try (InputStream input = response.body()) {
                message = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            throw new IllegalStateException("共享技能文件下载失败：" + message);
        }
        return new SandboxDownload(
                response.body(),
                response.headers().firstValue("Content-Type").orElse("application/octet-stream"),
                response.headers().firstValue("Content-Disposition").orElse(""),
                response.headers().firstValueAsLong("Content-Length").orElse(-1L)
        );
    }

    public JsonNode list(int uid, String path) {
        ObjectNode body = DPUtil.objectNode();
        body.put("path", DPUtil.parseString(path));
        return request("POST", instancePath(uid, "/v1/files/list"), body, "application/json");
    }

    public JsonNode stat(int uid, String path) {
        ObjectNode body = DPUtil.objectNode();
        body.put("path", DPUtil.parseString(path));
        return request("POST", instancePath(uid, "/v1/files/stat"), body, "application/json");
    }

    public JsonNode mkdir(int uid, String path) {
        ObjectNode body = DPUtil.objectNode();
        body.put("path", DPUtil.parseString(path));
        return request("POST", instancePath(uid, "/v1/files/mkdir"), body, "application/json");
    }

    public JsonNode delete(int uid, String path) {
        ObjectNode body = DPUtil.objectNode();
        body.put("path", DPUtil.parseString(path));
        return request("POST", instancePath(uid, "/v1/files/delete"), body, "application/json");
    }

    public JsonNode transfer(int uid, String action, String from, String to, boolean overwrite) {
        ObjectNode body = DPUtil.objectNode();
        body.put("from", DPUtil.parseString(from));
        body.put("to", DPUtil.parseString(to));
        body.put("overwrite", overwrite);
        return request("POST", instancePath(uid, "/v1/files/" + action), body, "application/json");
    }

    public JsonNode usage(int uid) {
        return request("GET", instancePath(uid, "/v1/usage"), null, null);
    }

    public JsonNode upload(int uid, String path, MultipartFile file) throws IOException {
        requireEnabled();
        String boundary = "----fs-sandbox-" + UUID.randomUUID();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        String filename = null == file.getOriginalFilename() ? "upload.bin" : file.getOriginalFilename();
        String contentType = null == file.getContentType() ? "application/octet-stream" : file.getContentType();
        output.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" +
                filename.replace("\"", "_") + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        file.getInputStream().transferTo(output);
        output.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        String url = controlUrl() + instancePath(uid, "/v1/files/upload") +
                "?path=" + URLEncoder.encode(DPUtil.parseString(path), StandardCharsets.UTF_8);
        HttpRequest request = baseRequest(url)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(output.toByteArray()))
                .build();
        return send(request);
    }

    public SandboxDownload download(int uid, String path) throws IOException, InterruptedException {
        requireEnabled();
        String url = controlUrl() + instancePath(uid, "/v1/files/download") +
                "?path=" + URLEncoder.encode(DPUtil.parseString(path), StandardCharsets.UTF_8);
        HttpRequest request = baseRequest(url).GET().build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String message;
            try (InputStream input = response.body()) {
                message = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            throw new IllegalStateException("沙箱文件下载失败：" + message);
        }
        return new SandboxDownload(
                response.body(),
                response.headers().firstValue("Content-Type").orElse("application/octet-stream"),
                response.headers().firstValue("Content-Disposition").orElse(""),
                response.headers().firstValueAsLong("Content-Length").orElse(-1L)
        );
    }

    protected JsonNode request(String method, String path, ObjectNode body, String contentType) {
        requireEnabled();
        HttpRequest.Builder builder = baseRequest(controlUrl() + path);
        if (null != contentType) builder.header("Content-Type", contentType);
        if ("GET".equalsIgnoreCase(method)) {
            builder.GET();
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(
                    null == body ? "{}" : DPUtil.stringify(body), StandardCharsets.UTF_8));
        }
        return send(builder.build());
    }

    protected JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("沙箱服务调用失败（HTTP " + response.statusCode() + "）：" + response.body());
            }
            JsonNode result = DPUtil.parseJSON(response.body());
            return null == result || result.isMissingNode() ? DPUtil.objectNode() : result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("沙箱服务调用被中断", e);
        } catch (IOException e) {
            throw new IllegalStateException("沙箱服务调用失败：" + e.getMessage(), e);
        }
    }

    protected HttpRequest.Builder baseRequest(String url) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(1, properties.getRequestTimeout())))
                .header("Accept", "application/json");
        if (!DPUtil.empty(properties.getControlToken())) {
            builder.header("X-FS-Sandbox-Control-Token", properties.getControlToken());
        }
        return builder;
    }

    protected String controlUrl() {
        String value = DPUtil.parseString(properties.getControlUrl());
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    protected String instancePath(int uid, String path) {
        return "/v1/instances/" + uid + path;
    }

    /**
     * 创建或重启 runtime 时把当前登录会话传给 Control，由 Control 注入为容器环境变量。
     * API Key 调用未携带用户会话时为空，不影响仅使用服务身份的场景。
     */
    protected void putUserAccessToken(ObjectNode body) {
        String token = userAccessToken();
        if (!DPUtil.empty(token)) body.put("userAccessToken", token);
    }

    protected String userAccessToken() {
        if (null == rbacService) return "";
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) return "";
        return DPUtil.trim(rbacService.token(servletAttributes.getRequest()));
    }

    protected void requireEnabled() {
        if (!properties.isEnabled()) throw new IllegalStateException("沙箱功能未启用");
    }

    public record SandboxDownload(InputStream stream, String contentType, String contentDisposition, long contentLength) {
    }
}
