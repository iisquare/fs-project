package com.iisquare.fs.web.spark.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ProcessUtil;
import com.iisquare.fs.base.core.util.RestUtil;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 远程 Spark 集群客户端。
 *
 * 支持两种提交方式：
 * - command：通过 spark-submit 命令行提交（支持 --master spark://... / yarn / k8s://...）
 * - rest：通过 Spark Standalone 提交服务（/v1/submissions/create）提交
 *
 * 集群配置项（Cluster.content）：
 * {
 *   "submitType": "command" | "rest",
 *   "master": "spark://host:7077" | "yarn" | "k8s://...",
 *   "rest": "http://host:6066",       // Standalone提交服务地址
 *   "home": "/opt/spark",             // 集群参数，command方式使用
 *   "deployMode": "client" | "cluster",
 *   "resourceAmount": 4,             // 编排级总 core 上限，映射为 spark.cores.max
 *   "args": "",
 *   "conf": { "spark.executor.memory": "2g" }
 * }
 */
public class SparkClusterClient {

    public static final String ENTRY_CLASS = "com.iisquare.fs.app.spark.SparkApplication";
    private static final String DRIVER_EXTRA_JAVA_OPTIONS = "spark.driver.extraJavaOptions";
    private static final String EXECUTOR_EXTRA_JAVA_OPTIONS = "spark.executor.extraJavaOptions";
    /**
     * Spark 3.5 在 JDK 17 上需要访问 java.base 中的内部实现。
     * 远程 Standalone REST 提交不会自动继承 spark-submit 启动参数，需要显式下发。
     */
    private static final String JAVA_MODULE_OPTIONS = String.join(" ",
            "--add-opens=java.base/java.lang=ALL-UNNAMED",
            "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
            "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
            "--add-opens=java.base/java.io=ALL-UNNAMED",
            "--add-opens=java.base/java.net=ALL-UNNAMED",
            "--add-opens=java.base/java.nio=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
            "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
            "--add-opens=java.base/jdk.internal.ref=ALL-UNNAMED",
            "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
            "--add-opens=java.base/sun.nio.cs=ALL-UNNAMED",
            "--add-opens=java.base/sun.security.action=ALL-UNNAMED",
            "--add-opens=java.base/sun.util.calendar=ALL-UNNAMED",
            "--add-opens=java.security.jgss/sun.security.krb5=ALL-UNNAMED");
    private static final long TIMEOUT = 180L;

    public static Map<String, Object> test(JsonNode content) {
        String submitType = content.at("/submitType").asText("command");
        if ("rest".equalsIgnoreCase(submitType)) {
            String rest = rest(content);
            if (DPUtil.empty(rest)) return ApiUtil.result(2001, "提交服务地址不能为空", rest);
            RestUtil.Response response = RestUtil.get(rest + "/v1/submissions/status/probe");
            if (response.status() < 0) return ApiUtil.result(2002, "集群连接失败", response.toString());
            return ApiUtil.result(0, null, DPUtil.buildMap("reachable", true, "probe", response.body()));
        }
        String submit = submitBin(content);
        if (!new File(submit).isFile()) return ApiUtil.result(2003, "spark-submit不存在", submit);
        ProcessUtil.Result result = ProcessUtil.execute(Arrays.asList(submit, "--version"), null, 60, "UTF-8");
        if (!result.succeed()) return ApiUtil.result(2004, "spark-submit执行失败", result.output());
        return ApiUtil.result(0, null, DPUtil.buildMap("reachable", true, "version", result.output()));
    }

    public static Map<String, Object> submit(JsonNode content, String jobName, String diagramArg, Integer resourceAmount) {
        String submitType = content.at("/submitType").asText("command");
        if ("rest".equalsIgnoreCase(submitType)) {
            return submitByRest(content, jobName, diagramArg, resourceAmount);
        }
        return submitByCommand(content, jobName, diagramArg, resourceAmount);
    }

    private static Map<String, Object> submitByRest(JsonNode content, String jobName, String diagramArg, Integer resourceAmount) {
        String rest = rest(content);
        if (DPUtil.empty(rest)) return ApiUtil.result(2001, "提交服务地址不能为空", rest);
        String jar = content.at("/jar").asText("");
        if (DPUtil.empty(jar)) return ApiUtil.result(2005, "作业Jar路径不能为空", jar);
        ObjectNode body = DPUtil.objectNode();
        body.put("action", "CreateSubmissionRequest");
        body.put("appResource", jar);
        body.put("clientSparkVersion", org.apache.spark.package$.MODULE$.SPARK_VERSION());
        body.put("mainClass", content.at("/entryClass").asText(ENTRY_CLASS));
        ArrayNode appArgs = body.putArray("appArgs");
        appArgs.add(diagramArg);
        body.putObject("environmentVariables");
        ObjectNode conf = body.putObject("sparkProperties");
        conf.put("spark.app.name", DPUtil.empty(jobName) ? "fs-spark-job" : jobName);
        conf.put("spark.master", content.at("/master").asText("spark://localhost:7077"));
        conf.put("spark.submit.deployMode", "cluster");
        JsonNode extra = content.at("/conf");
        if (extra.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> iterator = extra.fields();
            while (iterator.hasNext()) {
                Map.Entry<String, JsonNode> entry = iterator.next();
                conf.put(entry.getKey(), entry.getValue().asText());
            }
        }
        conf.put(DRIVER_EXTRA_JAVA_OPTIONS, javaModuleOptions(extra, DRIVER_EXTRA_JAVA_OPTIONS));
        conf.put(EXECUTOR_EXTRA_JAVA_OPTIONS, javaModuleOptions(extra, EXECUTOR_EXTRA_JAVA_OPTIONS));
        // 编排级资源申请是硬上限，覆盖集群扩展配置中的同名项。
        int cores = cores(content, resourceAmount);
        if (cores > 0) conf.put("spark.cores.max", String.valueOf(cores));
        JsonNode jars = content.at("/jars");
        if (jars.isArray() && !jars.isEmpty()) {
            List<String> list = new ArrayList<>();
            for (JsonNode pluginJar : jars) {
                if (!DPUtil.empty(pluginJar.asText())) list.add(pluginJar.asText());
            }
            if (!list.isEmpty()) conf.put("spark.jars", String.join(",", list));
        }
        RestUtil.Response response = RestUtil.postJson(rest + "/v1/submissions/create", DPUtil.stringify(body));
        if (!response.succeed()) return ApiUtil.result(2006, "提交作业失败", response.toString());
        return ApiUtil.result(0, null, response.json());
    }

    private static Map<String, Object> submitByCommand(JsonNode content, String jobName, String diagramArg, Integer resourceAmount) {
        String submit = submitBin(content);
        if (!new File(submit).isFile()) return ApiUtil.result(2003, "spark-submit不存在", submit);
        String jar = content.at("/jar").asText("");
        if (DPUtil.empty(jar)) return ApiUtil.result(2005, "作业Jar路径不能为空", jar);
        if (!new File(jar).isFile()) return ApiUtil.result(2007, "作业Jar文件不存在", jar);
        List<String> command = new ArrayList<>();
        command.add(submit);
        command.add("--master");
        command.add(content.at("/master").asText("local"));
        command.add("--deploy-mode");
        command.add(content.at("/deployMode").asText("cluster"));
        command.add("--name");
        command.add(DPUtil.empty(jobName) ? "fs-spark-job" : jobName);
        command.add("--class");
        command.add(content.at("/entryClass").asText(ENTRY_CLASS));
        JsonNode conf = content.at("/conf");
        if (conf.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> iterator = conf.fields();
            while (iterator.hasNext()) {
                Map.Entry<String, JsonNode> entry = iterator.next();
                if (DRIVER_EXTRA_JAVA_OPTIONS.equals(entry.getKey())
                        || EXECUTOR_EXTRA_JAVA_OPTIONS.equals(entry.getKey())) {
                    continue;
                }
                command.add("--conf");
                command.add(entry.getKey() + "=" + entry.getValue().asText());
            }
        }
        command.add("--conf");
        command.add(DRIVER_EXTRA_JAVA_OPTIONS + "="
                + javaModuleOptions(conf, DRIVER_EXTRA_JAVA_OPTIONS));
        command.add("--conf");
        command.add(EXECUTOR_EXTRA_JAVA_OPTIONS + "="
                + javaModuleOptions(conf, EXECUTOR_EXTRA_JAVA_OPTIONS));
        JsonNode jars = content.at("/jars");
        if (jars.isArray() && !jars.isEmpty()) {
            List<String> list = new ArrayList<>();
            for (JsonNode pluginJar : jars) {
                if (!DPUtil.empty(pluginJar.asText())) list.add(pluginJar.asText());
            }
            if (!list.isEmpty()) {
                command.add("--jars");
                command.add(String.join(",", list));
            }
        }
        int cores = cores(content, resourceAmount);
        if (cores > 0) {
            command.add("--conf");
            command.add("spark.cores.max=" + cores);
        }
        // 旧集群的 parallelism 表示 executor 数量；编排级资源申请存在时不再混用该语义。
        int para = null != resourceAmount && resourceAmount > 0 ? 0 : content.at("/parallelism").asInt(0);
        if (para > 0) {
            command.add("--num-executors");
            command.add(String.valueOf(para));
        }
        String args = content.at("/args").asText("");
        command.add(jar);
        if (!DPUtil.empty(args)) command.addAll(DPUtil.array2list(DPUtil.explode(" ", args)));
        command.add(diagramArg);
        ProcessUtil.Result result = ProcessUtil.execute(command, null, TIMEOUT, "UTF-8");
        if (!result.succeed()) return ApiUtil.result(2008, "命令行提交失败", result.output());
        String appId = regex(result.output(), "Application ID\\s*[:：]\\s*([\\w\\-]+)", 1);
        if (DPUtil.empty(appId)) appId = regex(result.output(), "app-\\d{14}-\\d{4}", 0).replace("\n", "");
        if (DPUtil.empty(appId)) appId = UUID.randomUUID().toString();
        ObjectNode json = DPUtil.objectNode();
        json.put("submissionId", appId);
        json.put("output", result.output());
        return ApiUtil.result(0, null, json);
    }

    public static Map<String, Object> status(JsonNode content, String jobId) {
        String submitType = content.at("/submitType").asText("command");
        if (!"rest".equalsIgnoreCase(submitType)) {
            return ApiUtil.result(2012,
                    "当前 Spark 集群通过命令行提交且未配置 REST 状态服务，无法查询运行状态", jobId);
        }
        String rest = rest(content);
        if (DPUtil.empty(rest) || DPUtil.empty(jobId)) return ApiUtil.result(2001, "提交服务地址或作业标识不能为空", jobId);
        RestUtil.Response response = RestUtil.get(rest + "/v1/submissions/status/" + jobId);
        if (response.status() == 404) {
            ObjectNode data = DPUtil.objectNode();
            data.put("driverState", "NOT_FOUND");
            data.put("submissionId", jobId);
            return ApiUtil.result(0, null, data);
        }
        if (!response.succeed()) return ApiUtil.result(2009, "查询作业状态失败", response.toString());
        return ApiUtil.result(0, null, response.json());
    }

    public static Map<String, Object> cancel(JsonNode content, String jobId) {
        String submitType = content.at("/submitType").asText("command");
        if (!"rest".equalsIgnoreCase(submitType)) return ApiUtil.result(2010, "命令行提交的作业不支持远程取消", jobId);
        String rest = rest(content);
        if (DPUtil.empty(rest) || DPUtil.empty(jobId)) return ApiUtil.result(2001, "提交服务地址或作业标识不能为空", jobId);
        RestUtil.Response response = RestUtil.postJson(rest + "/v1/submissions/kill/" + jobId, "{}");
        if (!response.succeed()) return ApiUtil.result(2011, "取消作业失败", response.toString());
        return ApiUtil.result(0, null, response.json());
    }

    /**
     * 按需读取 Spark Standalone Driver 的 stdout/stderr。
     * 日志不落库，仅读取 Worker 当前保留的最后一段内容。
     */
    public static Map<String, Object> jobLog(
            JsonNode content, String jobId, String logType, Integer byteLength) {
        String submitType = content.at("/submitType").asText("command");
        if (!"rest".equalsIgnoreCase(submitType)) {
            return ApiUtil.result(2013, "仅 Standalone REST 提交的作业支持读取 Driver 日志", jobId);
        }
        if (DPUtil.empty(jobId)) return ApiUtil.result(2014, "远程作业标识不能为空", jobId);
        String type = "stderr".equalsIgnoreCase(logType) ? "stderr" : "stdout";
        int size = null == byteLength ? 102400 : Math.max(4096, Math.min(byteLength, 1048576));
        String masterUi = normalizeBase(content.at("/webUi").asText(""));
        if (DPUtil.empty(masterUi)) {
            return ApiUtil.result(2015, "未配置 Spark Master WebUI，请完善计算集群配置", jobId);
        }
        JsonNode status = submissionStatus(content, jobId);
        String driverId = status.path("submissionId").asText(jobId);
        String workerId = status.path("workerId").asText("");
        String workerUi = resolveWorkerUi(masterUi, workerId, driverId);
        if (DPUtil.empty(workerUi)) {
            return ApiUtil.result(2016,
                    "无法从 Master WebUI 定位作业所在的 Spark Worker，请检查配置和网络连通性",
                    DPUtil.buildMap("driverId", driverId, "workerId", workerId));
        }
        String driverParam = encode(driverId);
        String endpoint = workerUi + "/log?driverId=" + driverParam
                + "&logType=" + type + "&byteLength=" + size;
        RestUtil.Response response = RestUtil.get(endpoint);
        if (!response.succeed()) {
            return ApiUtil.result(2017, "读取 Spark Driver 日志失败", response.toString());
        }
        ObjectNode data = DPUtil.objectNode();
        data.put("driverId", driverId);
        data.put("workerId", workerId);
        data.put("workerUi", workerUi);
        data.put("logType", type);
        data.put("size", size);
        data.put("content", response.body());
        data.put("stdoutUrl", workerUi + "/logPage/?driverId=" + driverParam + "&logType=stdout");
        data.put("stderrUrl", workerUi + "/logPage/?driverId=" + driverParam + "&logType=stderr");
        return ApiUtil.result(0, null, data);
    }

    public static String diagramArg(String url, JsonNode diagram) {
        if (!DPUtil.empty(url)) return url;
        return Base64.getEncoder().encodeToString(DPUtil.stringify(diagram).getBytes());
    }

    private static String submitBin(JsonNode content) {
        String home = content.at("/home").asText("");
        return DPUtil.empty(home) ? "" : (home + "/bin/spark-submit");
    }

    /**
     * 编排级申请数量映射为 Spark 的总 core 上限；0 表示沿用引擎/集群默认值。
     */
    private static int cores(JsonNode content, Integer resourceAmount) {
        int requested = null == resourceAmount ? 0 : resourceAmount;
        if (requested < 1) requested = content.at("/resourceAmount").asInt(0);
        return Math.max(0, requested);
    }

    private static String rest(JsonNode content) {
        String rest = content.at("/rest").asText("");
        if (!DPUtil.empty(rest) && rest.endsWith("/")) rest = rest.substring(0, rest.length() - 1);
        return rest;
    }

    private static String javaModuleOptions(JsonNode conf, String property) {
        String options = conf.isObject() ? conf.path(property).asText("") : "";
        return DPUtil.empty(options) ? JAVA_MODULE_OPTIONS : options + " " + JAVA_MODULE_OPTIONS;
    }

    private static JsonNode submissionStatus(JsonNode content, String jobId) {
        String rest = rest(content);
        if (DPUtil.empty(rest)) return DPUtil.objectNode();
        RestUtil.Response response = RestUtil.get(
                rest + "/v1/submissions/status/" + encode(jobId));
        JsonNode json = response.succeed() ? response.json() : null;
        return null == json ? DPUtil.objectNode() : json;
    }

    private static String resolveWorkerUi(String masterUi, String workerId, String driverId) {
        RestUtil.Response response = RestUtil.get(masterUi + "/json/");
        if (response.succeed()) {
            JsonNode json = response.json();
            if (null != json && json.isObject()) {
                String targetWorker = DPUtil.empty(workerId) ? driverWorker(json, driverId) : workerId;
                for (JsonNode worker : json.path("workers")) {
                    if (!DPUtil.empty(targetWorker) && !targetWorker.equals(worker.path("id").asText(""))) {
                        continue;
                    }
                    String address = normalizeBase(worker.path("webuiaddress").asText(""));
                    if (!DPUtil.empty(address)) return address;
                }
                JsonNode workers = json.path("workers");
                if (DPUtil.empty(targetWorker) && workers.isArray() && workers.size() == 1) {
                    String address = normalizeBase(workers.get(0).path("webuiaddress").asText(""));
                    if (!DPUtil.empty(address)) return address;
                }
            }
        }
        return "";
    }

    private static String driverWorker(JsonNode master, String driverId) {
        if (null == master || DPUtil.empty(driverId)) return "";
        for (String field : new String[]{"activedrivers", "completeddrivers"}) {
            for (JsonNode driver : master.path(field)) {
                if (driverId.equals(driver.path("id").asText(""))) {
                    return driver.path("worker").asText("");
                }
            }
        }
        return "";
    }

    private static String normalizeBase(String url) {
        String result = DPUtil.trim(url);
        while (!DPUtil.empty(result) && result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String encode(String value) {
        return URLEncoder.encode(null == value ? "" : value, StandardCharsets.UTF_8);
    }

    private static String regex(String text, String pattern, int group) {
        List<String> list = DPUtil.matcher(pattern, DPUtil.parseString(text), true);
        if (list.size() <= group) return "";
        return list.get(group);
    }

}
