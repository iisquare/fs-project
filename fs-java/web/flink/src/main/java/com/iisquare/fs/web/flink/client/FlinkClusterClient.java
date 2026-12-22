package com.iisquare.fs.web.flink.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ProcessUtil;
import com.iisquare.fs.base.core.util.RestUtil;
import org.apache.flink.configuration.PipelineOptions;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 远程 Flink 集群客户端。
 *
 * 支持两种提交方式：
 * - rest：通过 Flink REST API 上传作业Jar后运行（/jars/upload + /jars/{id}/run）
 * - command：通过 flink run -m 命令行提交
 *
 * 集群配置项（Cluster.content）：
 * {
 *   "submitType": "rest" | "command",
 *   "rest": "http://host:8081",       // Flink REST 地址
 *   "webUi": "http://host:8081",      // 浏览器可访问的 WebUI，可选
 *   "jobmanager": "host:8081",        // flink run -m 目标地址
 *   "home": "/opt/flink",             // 集群参数，command方式使用
 *   "parallelism": 2,
 *   "resourceAmount": 4,             // 编排级资源数量，优先于 parallelism
 *   "args": ""
 * }
 */
public class FlinkClusterClient {

    public static final String ENTRY_CLASS = "com.iisquare.fs.app.flink.FlinkApplication";
    private static final long TIMEOUT = 120L;
    private static final int MAX_TASK_MANAGERS = 16;
    private static final int DEFAULT_LOG_BYTES = 102400;
    private static final int MAX_LOG_BYTES = 1048576;

    public static Map<String, Object> test(JsonNode content) {
        if (null == content || !content.isObject()) {
            return ApiUtil.result(2001, "集群配置内容不能为空", null);
        }
        String rest = rest(content);
        if (DPUtil.empty(rest)) return ApiUtil.result(2001, "REST地址不能为空", rest);
        RestUtil.Response response = RestUtil.get(rest + "/overview");
        if (!response.succeed()) return ApiUtil.result(2002, "集群连接失败", response.toString());
        return ApiUtil.result(0, null, response.json());
    }

    public static Map<String, Object> submit(JsonNode content, String jobName, String diagramArg, Integer resourceAmount) {
        return submit(content, jobName, diagramArg, resourceAmount, "", false);
    }

    public static Map<String, Object> submit(JsonNode content, String jobName, String diagramArg,
                                             Integer resourceAmount, String savepointPath,
                                             boolean allowNonRestoredState) {
        return submit(content, jobName, diagramArg, resourceAmount,
                savepointPath, allowNonRestoredState, List.of());
    }

    /**
     * 提交远程作业。固定作业 JAR 保持原样，本次编排实际引用的节点 JAR
     * 通过 Flink 用户代码 classpath 附加到 Driver、JobManager 和 TaskManager。
     */
    public static Map<String, Object> submit(JsonNode content, String jobName, String diagramArg,
                                             Integer resourceAmount, String savepointPath,
                                             boolean allowNonRestoredState,
                                             List<String> nodeJarUris) {
        String submitType = content.at("/submitType").asText("rest");
        String rest = rest(content);
        if (DPUtil.empty(diagramArg)) return ApiUtil.result(2003, "编排参数不能为空", diagramArg);
        if ("command".equalsIgnoreCase(submitType)) {
            return submitByCommand(content, jobName, diagramArg, resourceAmount,
                    savepointPath, allowNonRestoredState, nodeJarUris);
        }
        if (DPUtil.empty(rest)) return ApiUtil.result(2001, "REST地址不能为空", rest);
        String jar = content.at("/jar").asText("");
        if (DPUtil.empty(jar)) return ApiUtil.result(2003, "作业Jar路径不能为空", jar);
        File file = new File(jar);
        if (!file.exists() || !file.isFile()) return ApiUtil.result(2004, "作业Jar文件不存在", jar);
        byte[] data;
        try {
            data = Files.readAllBytes(file.toPath());
        } catch (Exception e) {
            return ApiUtil.result(2005, "读取作业Jar失败", e.getMessage());
        }
        RestUtil.Response upload = RestUtil.upload(rest + "/jars/upload", "jarfile", file.getName(), data, TIMEOUT);
        if (!upload.succeed()) return ApiUtil.result(2006, "上传作业Jar失败", upload.toString());
        String filename = upload.json().at("/filename").asText("");
        String jarId = DPUtil.empty(filename) ? "" : filename.substring(filename.lastIndexOf('/') + 1);
        if (DPUtil.empty(jarId)) return ApiUtil.result(2007, "无法解析作业Jar标识", upload.body());
        ObjectNode body = runRequestBody(
                content, diagramArg, resourceAmount, savepointPath,
                allowNonRestoredState, nodeJarUris);
        RestUtil.Response run = RestUtil.postJson(rest + "/jars/" + jarId + "/run", DPUtil.stringify(body));
        if (!run.succeed()) return ApiUtil.result(2008, "提交作业失败", run.toString());
        return ApiUtil.result(0, null, run.json());
    }

    private static Map<String, Object> submitByCommand(JsonNode content, String jobName, String diagramArg,
                                                       Integer resourceAmount, String savepointPath,
                                                       boolean allowNonRestoredState,
                                                       List<String> nodeJarUris) {
        String home = content.at("/home").asText("");
        String jar = content.at("/jar").asText("");
        if (DPUtil.empty(home)) return ApiUtil.result(2003, "安装目录不能为空", home);
        if (DPUtil.empty(jar)) return ApiUtil.result(2003, "作业Jar路径不能为空", jar);
        if (!new File(jar).isFile()) return ApiUtil.result(2004, "作业Jar文件不存在", jar);
        List<String> command = runCommand(
                content, diagramArg, resourceAmount, savepointPath,
                allowNonRestoredState, nodeJarUris);
        ProcessUtil.Result result = ProcessUtil.execute(command, null, TIMEOUT, "UTF-8");
        if (!result.succeed()) return ApiUtil.result(2009, "命令行提交失败", result.output());
        String jobId = regex(result.output(), "JobID\\s*[:：]?\\s*([0-9a-fA-F]+)", 1);
        ObjectNode json = DPUtil.objectNode();
        json.put("jobid", DPUtil.empty(jobId) ? UUID.randomUUID().toString().replace("-", "") : jobId);
        json.put("output", result.output());
        return ApiUtil.result(0, null, json);
    }

    private static List<String> runCommand(
            JsonNode content, String diagramArg, Integer resourceAmount,
            String savepointPath, boolean allowNonRestoredState,
            List<String> nodeJarUris) {
        List<String> command = new ArrayList<>();
        String home = content.at("/home").asText("");
        String jar = content.at("/jar").asText("");
        String bin = DPUtil.empty(home) ? "flink" : (home + "/bin/flink");
        command.add(bin);
        command.add("run");
        String jobmanager = content.at("/jobmanager").asText("");
        if (!DPUtil.empty(jobmanager)) {
            command.add("-m");
            command.add(jobmanager);
        }
        if (!DPUtil.empty(savepointPath)) {
            command.add("-s");
            command.add(savepointPath);
            if (allowNonRestoredState) command.add("--allowNonRestoredState");
        }
        for (String uri : normalizeJarUris(nodeJarUris)) {
            command.add("-C");
            command.add(uri);
        }
        command.add("-c");
        command.add(content.at("/entryClass").asText(ENTRY_CLASS));
        int para = parallelism(content, resourceAmount);
        command.add("-p");
        command.add(String.valueOf(Math.max(1, para)));
        command.add(jar);
        for (JsonNode arg : programArgs(content, diagramArg)) {
            command.add(arg.asText());
        }
        return command;
    }

    private static ObjectNode runRequestBody(
            JsonNode content, String diagramArg, Integer resourceAmount,
            String savepointPath, boolean allowNonRestoredState,
            List<String> nodeJarUris) {
        ObjectNode body = DPUtil.objectNode();
        body.put("entryClass", content.at("/entryClass").asText(ENTRY_CLASS));
        // Flink 2.2 将 JarRun 的 programArgs 字符串改为 programArgsList 字符串数组。
        body.set("programArgsList", programArgs(content, diagramArg));
        int para = parallelism(content, resourceAmount);
        body.put("parallelism", Math.max(1, para));
        body.put("jobId", UUID.randomUUID().toString().replace("-", ""));
        if (!DPUtil.empty(savepointPath)) {
            body.put("savepointPath", savepointPath);
            body.put("allowNonRestoredState", allowNonRestoredState);
        }
        List<String> jars = normalizeJarUris(nodeJarUris);
        if (!jars.isEmpty()) {
            // JarRun 会以固定作业 JAR 覆盖 pipeline.jars，附加 URL 必须放 classpaths。
            body.putObject("flinkConfiguration").put(
                    PipelineOptions.CLASSPATHS.key(), String.join(";", jars));
        }
        return body;
    }

    public static Map<String, Object> status(JsonNode content, String jobId) {
        String rest = rest(content);
        if (DPUtil.empty(rest) || DPUtil.empty(jobId)) return ApiUtil.result(2001, "REST地址或作业标识不能为空", jobId);
        RestUtil.Response response = RestUtil.get(rest + "/jobs/" + jobId);
        if (response.status() == 404) {
            ObjectNode data = DPUtil.objectNode();
            data.put("state", "NOT_FOUND");
            data.put("jobId", jobId);
            return ApiUtil.result(0, null, data);
        }
        if (!response.succeed()) return ApiUtil.result(2010, "查询作业状态失败", response.toString());
        JsonNode body = response.json();
        if (null == body || !body.isObject()) return ApiUtil.result(2011, "远程状态返回格式异常", response.body());
        ObjectNode data = (ObjectNode) body;
        if ("FAILED".equalsIgnoreCase(data.path("state").asText(""))) {
            RestUtil.Response exceptions = RestUtil.get(rest + "/jobs/" + jobId + "/exceptions");
            JsonNode exceptionBody = exceptions.succeed() ? exceptions.json() : null;
            if (null != exceptionBody && exceptionBody.isObject()) {
                JsonNode rootCause = exceptionBody.at("/root-exception");
                if (!rootCause.isMissingNode() && !rootCause.isNull()) {
                    data.put("exception", rootCause.asText(""));
                }
            }
        }
        appendCheckpoint(rest, jobId, data);
        return ApiUtil.result(0, null, data);
    }

    /**
     * 尽量取得最近一次完成检查点的外部路径。控制面在集群重启前保存该指针后，
     * 即使后续无法读取旧 JobManager，也能从持久化检查点恢复。
     */
    private static void appendCheckpoint(String rest, String jobId, ObjectNode data) {
        RestUtil.Response response = RestUtil.get(rest + "/jobs/" + jobId + "/checkpoints");
        if (!response.succeed()) return;
        JsonNode latest = response.json().at("/latest/completed");
        if (!latest.isObject()) return;
        String path = DPUtil.trim(latest.path("external_path").asText(""));
        if (DPUtil.empty(path)) path = DPUtil.trim(latest.path("path").asText(""));
        if (DPUtil.empty(path)) path = DPUtil.trim(latest.path("location").asText(""));
        if (!DPUtil.empty(path)) data.put("checkpointPath", path);
        long checkpointTime = latest.path("latest_ack_timestamp").asLong(0L);
        if (checkpointTime < 1L) checkpointTime = latest.path("trigger_timestamp").asLong(0L);
        if (checkpointTime > 0L) data.put("checkpointTime", checkpointTime);
        data.put("checkpointId", latest.path("id").asLong(0L));
    }

    /**
     * 按需读取远程 Flink 作业相关日志。JobManager 日志从 REST 当前实例读取，
     * TaskManager 日志按作业 subtask 中的 taskmanager-id 定位，避免汇总无关节点。
     * 日志内容不落库，只在请求中返回最后一段内容。
     */
    public static Map<String, Object> jobLog(
            JsonNode content, String jobId, String logType, Integer byteLength) {
        String rest = rest(content);
        if (DPUtil.empty(rest)) return ApiUtil.result(2001, "REST地址不能为空", rest);
        if (DPUtil.empty(jobId)) return ApiUtil.result(2014, "远程作业标识不能为空", jobId);
        String scope = normalizeLogType(logType);
        int size = null == byteLength
                ? DEFAULT_LOG_BYTES : Math.max(4096, Math.min(byteLength, MAX_LOG_BYTES));
        String webUi = webUi(content, rest);
        StringBuilder logs = new StringBuilder();
        boolean console = "stdout".equals(scope);
        Set<String> taskManagerIds = "jobmanager".equals(scope)
                ? new LinkedHashSet<>() : taskManagerIds(rest, jobId);
        ObjectNode data = DPUtil.objectNode();
        data.put("jobId", jobId);
        data.put("logType", scope);
        data.put("size", size);
        data.put("webUi", webUi);
        data.put("runningJobUrl", jobPageUrl(webUi, "running", jobId));
        data.put("completedJobUrl", jobPageUrl(webUi, "completed", jobId));
        data.put("jobManagerUrl", webUi + "/#/job-manager/logs");
        ArrayNode taskManagers = data.putArray("taskmanagers");
        ArrayNode warnings = data.putArray("warnings");
        List<String> loadedSources = new ArrayList<>();

        if (!"taskmanager".equals(scope)) {
            String source = console ? "JobManager stdout" : "JobManager";
            RestUtil.Response response = RestUtil.get(
                    rest + "/jobmanager/" + (console ? "stdout" : "log"));
            if (response.succeed()) {
                if (appendLog(logs, source, response.body(), size)) {
                    loadedSources.add(source);
                }
            } else {
                warnings.add(source + " 读取失败：" + response);
            }
        }

        for (String taskManagerId : taskManagerIds) {
            ObjectNode manager = taskManagers.addObject();
            manager.put("id", taskManagerId);
            manager.put("url", webUi + "/#/task-manager/" + taskManagerId
                    + (console ? "/stdout" : "/logs"));
            String source = "TaskManager " + taskManagerId + (console ? " stdout" : "");
            RestUtil.Response response = RestUtil.get(rest + "/taskmanagers/" + taskManagerId
                    + (console ? "/stdout" : "/log"));
            if (!response.succeed()) {
                manager.put("loaded", false);
                warnings.add(source + " 读取失败：" + response);
                continue;
            }
            manager.put("loaded", true);
            if (appendLog(logs, source, response.body(), size)) {
                loadedSources.add(source);
            }
        }

        if ("taskmanager".equals(scope) && taskManagerIds.isEmpty()) {
            warnings.add("未找到该作业使用的 TaskManager，作业可能已结束或节点已退出");
        }
        String contentText = tail(logs.toString(), size);
        data.put("content", contentText);
        int bytes = contentText.getBytes(StandardCharsets.UTF_8).length;
        data.put("contentBytes", bytes);
        data.put("truncated", bytes >= size);
        String summary = loadedSources.isEmpty()
                ? (console ? "未读取到控制台输出" : "未读取到可用日志")
                : "已读取 " + String.join("、", loadedSources);
        data.put("summary", summary);
        String pageSuffix = console ? "stdout" : "logs";
        data.put("logPageUrl", taskManagerIds.isEmpty()
                ? webUi + "/#/job-manager/" + pageSuffix
                : webUi + "/#/task-manager/" + taskManagerIds.iterator().next() + "/" + pageSuffix);
        if (contentText.isEmpty() && !warnings.isEmpty()) {
            return ApiUtil.result(2020, console ? "读取 Flink 控制台输出失败" : "读取 Flink 运行日志失败", data);
        }
        return ApiUtil.result(0, null, data);
    }

    public static Map<String, Object> cancel(JsonNode content, String jobId) {
        String rest = rest(content);
        if (DPUtil.empty(rest) || DPUtil.empty(jobId)) return ApiUtil.result(2001, "REST地址或作业标识不能为空", jobId);
        RestUtil.Response response = RestUtil.request("PATCH", rest + "/jobs/" + jobId + "?mode=cancel", null, "", 60);
        if (!response.succeed()) return ApiUtil.result(2011, "取消作业失败", response.toString());
        return ApiUtil.result(0, null, true);
    }

    public static String diagramArg(String url, JsonNode diagram) {
        if (!DPUtil.empty(url)) return url;
        return Base64.getEncoder().encodeToString(DPUtil.stringify(diagram).getBytes());
    }

    /**
     * 提取本次编排实际引用的远程节点 JAR，跳过本机 classpath 模式和重复地址。
     */
    public static List<String> nodeJarUris(JsonNode diagram) {
        Set<String> result = new LinkedHashSet<>();
        JsonNode nodes = diagram.at("/nodes");
        if (nodes.isArray()) {
            for (JsonNode node : nodes) {
                if (!node.isObject() || !"Jar".equals(node.at("/type").asText())) continue;
                JsonNode options = node.at("/options");
                if (!options.isObject()) continue;
                String uri = DPUtil.trim(options.at("/jarURI").asText(""));
                if (!DPUtil.empty(uri)) result.add(uri);
            }
        }
        return new ArrayList<>(result);
    }

    private static List<String> normalizeJarUris(List<String> values) {
        Set<String> result = new LinkedHashSet<>();
        if (null != values) {
            for (String value : values) {
                String uri = DPUtil.trim(value);
                if (!DPUtil.empty(uri)) result.add(uri);
            }
        }
        return new ArrayList<>(result);
    }

    static ArrayNode programArgs(JsonNode content, String diagramArg) {
        ArrayNode result = DPUtil.arrayNode();
        // FlinkApplication约定首个程序参数必须是编排快照地址或Base64内容。
        result.add(diagramArg);
        String configured = content.at("/args").asText("");
        if (DPUtil.empty(configured)) return result;
        String current = "";
        char quote = 0;
        for (char ch : configured.toCharArray()) {
            if ((ch == '"' || ch == '\'') && (quote == 0 || quote == ch)) {
                quote = quote == 0 ? ch : 0;
                continue;
            }
            if (Character.isWhitespace(ch) && quote == 0) {
                if (!current.isEmpty()) {
                    result.add(current);
                    current = "";
                }
                continue;
            }
            current += ch;
        }
        if (!current.isEmpty()) result.add(current);
        return result;
    }

    /**
     * 编排级资源申请优先；旧数据继续使用集群 parallelism，最后回退到引擎默认值。
     */
    private static int parallelism(JsonNode content, Integer resourceAmount) {
        int requested = null == resourceAmount ? 0 : resourceAmount;
        if (requested < 1) requested = content.at("/resourceAmount").asInt(0);
        if (requested < 1) requested = content.at("/parallelism").asInt(1);
        return Math.max(1, requested);
    }

    /**
     * 通过各顶点 subtask 的 taskmanager-id 定位作业实际使用的节点。
     */
    private static Set<String> taskManagerIds(String rest, String jobId) {
        Set<String> result = new LinkedHashSet<>();
        RestUtil.Response response = RestUtil.get(rest + "/jobs/" + jobId);
        JsonNode body = response.succeed() ? response.json() : null;
        JsonNode vertices = null == body ? null : body.path("vertices");
        if (null == vertices || !vertices.isArray() || vertices.isEmpty()) {
            // 兼容部分旧版本或代理实现仍使用独立 vertices 资源的情况。
            response = RestUtil.get(rest + "/jobs/" + jobId + "/vertices");
            body = response.succeed() ? response.json() : null;
            vertices = null == body ? null : body.path("vertices");
        }
        if (null == vertices || !vertices.isArray()) return result;
        int checked = 0;
        for (JsonNode vertex : vertices) {
            if (checked++ >= 32 || result.size() >= MAX_TASK_MANAGERS) break;
            String vertexId = vertex.path("id").asText("");
            if (DPUtil.empty(vertexId)) continue;
            RestUtil.Response detail = RestUtil.get(
                    rest + "/jobs/" + jobId + "/vertices/" + vertexId);
            JsonNode detailBody = detail.succeed() ? detail.json() : null;
            JsonNode subtasks = null == detailBody ? null : detailBody.path("subtasks");
            if (null == subtasks || !subtasks.isArray()) continue;
            for (JsonNode subtask : subtasks) {
                String taskManagerId = subtask.path("taskmanager-id").asText("");
                if (!DPUtil.empty(taskManagerId)) result.add(taskManagerId);
                if (result.size() >= MAX_TASK_MANAGERS) break;
            }
        }
        return result;
    }

    private static boolean appendLog(StringBuilder logs, String source, String content, int maxChars) {
        if (DPUtil.empty(content)) return false;
        String block = "\n\n===== " + source + " =====\n" + content;
        if (block.length() > maxChars) block = block.substring(block.length() - maxChars);
        int overflow = logs.length() + block.length() - maxChars;
        if (overflow > 0) logs.delete(0, Math.min(overflow, logs.length()));
        logs.append(block);
        return true;
    }

    private static String tail(String content, int maxBytes) {
        if (DPUtil.empty(content)) return "";
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) return content;
        int start = bytes.length - maxBytes;
        while (start < bytes.length && (bytes[start] & 0xC0) == 0x80) start++;
        return new String(bytes, start, bytes.length - start, StandardCharsets.UTF_8);
    }

    private static String pageUrl(String rest, String path) {
        return rest + "/#/" + path;
    }

    private static String jobPageUrl(String rest, String state, String jobId) {
        return pageUrl(rest, "job/" + state + "/" + jobId + "/overview");
    }

    private static String normalizeLogType(String logType) {
        if ("jobmanager".equalsIgnoreCase(logType)) return "jobmanager";
        if ("taskmanager".equalsIgnoreCase(logType)) return "taskmanager";
        if ("stdout".equalsIgnoreCase(logType) || "console".equalsIgnoreCase(logType)) return "stdout";
        return "all";
    }

    private static String rest(JsonNode content) {
        String rest = content.at("/rest").asText("");
        if (!DPUtil.empty(rest) && rest.endsWith("/")) rest = rest.substring(0, rest.length() - 1);
        return rest;
    }

    private static String webUi(JsonNode content, String fallback) {
        String webUi = DPUtil.trim(content.at("/webUi").asText(""));
        while (!DPUtil.empty(webUi) && webUi.endsWith("/")) {
            webUi = webUi.substring(0, webUi.length() - 1);
        }
        return DPUtil.empty(webUi) ? fallback : webUi;
    }

    private static String regex(String text, String pattern, int group) {
        List<String> list = DPUtil.matcher(pattern, DPUtil.parseString(text), true);
        if (list.size() <= group) return "";
        return list.get(group);
    }

}
