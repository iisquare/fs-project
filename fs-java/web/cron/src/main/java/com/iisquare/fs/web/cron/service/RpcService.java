package com.iisquare.fs.web.cron.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.FileUtil;
import com.iisquare.fs.base.core.util.ValidateUtil;
import com.iisquare.fs.web.core.mvc.FeignInterceptor;
import com.iisquare.fs.web.cron.dao.RpcLogDao;
import com.iisquare.fs.web.cron.entity.RpcLog;
import com.iisquare.fs.web.cron.job.RpcJob;
import org.apache.http.Header;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.quartz.*;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class RpcService implements DisposableBean {

    @Autowired
    NodeService nodeService;
    @Autowired
    RpcLogDao rpcLogDao;
    @Autowired
    Environment environment;

    private final CloseableHttpClient client;

    public RpcService() {
        PoolingHttpClientConnectionManager pooling = new PoolingHttpClientConnectionManager();
        pooling.setMaxTotal(500);
        pooling.setDefaultMaxPerRoute(100);
        this.client = HttpClientBuilder.create().setConnectionManager(pooling).build();
    }

    @Override
    public void destroy() throws Exception {
        FileUtil.close(client);
    }

    public Map<String, Object> sync(Map<?, ?> param) {
        Scheduler scheduler = nodeService.scheduler();
        if (null == scheduler) return ApiUtil.result(1500, "调度服务未就绪", null);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        if (DPUtil.empty(name)) return ApiUtil.result(1001, "作业名称不能为空", name);
        String group = DPUtil.trim(DPUtil.parseString(param.get("group")));
        if (DPUtil.empty(group)) return ApiUtil.result(1002, "作业分组不能为空", group);
        String app = DPUtil.trim(DPUtil.parseString(param.get("app")));
        if (DPUtil.empty(app)) return ApiUtil.result(1003, "应用名称不能为空", app);
        String uri = DPUtil.trim(DPUtil.parseString(param.get("uri")));
        if (DPUtil.empty(uri)) return ApiUtil.result(1004, "调用路径不能为空", uri);

        JobDataMap data = new JobDataMap();
        for (Map.Entry<?, ?> entry : param.entrySet()) {
            data.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        String description = DPUtil.trim(DPUtil.parseString(param.get("description")));
        if (DPUtil.empty(description)) description = String.format("RPC调用：%s%s", app, uri);
        JobDetail detail = JobBuilder.newJob(RpcJob.class)
                .withIdentity(JobKey.jobKey(name, group))
                .withDescription(description)
                .storeDurably()
                .usingJobData(data)
                .build();
        try {
            scheduler.addJob(detail, true);
        } catch (Exception e) {
            return ApiUtil.result(5001, "保存RPC作业失败", e.getMessage());
        }

        List<String> expressions = DPUtil.parseStringList(param.get("expression"));
        if (expressions.isEmpty()) {
            return ApiUtil.result(0, null, DPUtil.buildMap("jobKey", detail.getKey().toString()));
        }
        try {
            return syncTriggers(scheduler, detail.getKey(), expressions, data);
        } catch (Exception e) {
            return ApiUtil.result(5002, "同步RPC触发器失败", e.getMessage());
        }
    }

    private Map<String, Object> syncTriggers(Scheduler scheduler, JobKey jobKey, List<String> expressions, JobDataMap data) throws Exception {
        Set<TriggerKey> desired = new LinkedHashSet<>();
        boolean hasExisting = false;
        boolean allExistingPaused = true;
        for (Trigger trigger : scheduler.getTriggersOfJob(jobKey)) {
            hasExisting = true;
            if (!Trigger.TriggerState.PAUSED.equals(scheduler.getTriggerState(trigger.getKey()))) {
                allExistingPaused = false;
                break;
            }
        }
        for (int index = 0; index < expressions.size(); index++) {
            String expression = DPUtil.trim(expressions.get(index));
            if (DPUtil.empty(expression)) continue;
            TriggerKey triggerKey = TriggerKey.triggerKey(jobKey.getName() + "@" + index, jobKey.getGroup());
            desired.add(triggerKey);
            TriggerBuilder<CronTrigger> builder = TriggerBuilder.newTrigger()
                    .withIdentity(triggerKey)
                    .forJob(jobKey)
                    .withDescription(String.format("RPC调用表达式%d", index))
                    .usingJobData(data)
                    .withSchedule(CronScheduleBuilder.cronSchedule(expression)
                            .withMisfireHandlingInstructionDoNothing());
            Trigger oldTrigger = scheduler.getTrigger(triggerKey);
            if (null == oldTrigger) {
                scheduler.scheduleJob(builder.build());
                if (hasExisting && allExistingPaused) {
                    scheduler.pauseTrigger(triggerKey); // 已暂停作业新增计划时保持暂停
                }
            } else {
                Trigger.TriggerState oldState = scheduler.getTriggerState(triggerKey);
                scheduler.rescheduleJob(triggerKey, builder.build());
                if (Trigger.TriggerState.PAUSED.equals(oldState)) {
                    scheduler.pauseTrigger(triggerKey); // 修改表达式后保持原有暂停状态
                }
            }
        }
        // 覆盖式清理：当前作业下不在本次表达式列表中的触发器全部移除
        for (Trigger trigger : scheduler.getTriggersOfJob(jobKey)) {
            if (desired.contains(trigger.getKey())) continue;
            scheduler.unscheduleJob(trigger.getKey());
        }
        return ApiUtil.result(0, null, DPUtil.buildMap("jobKey", jobKey.toString(), "triggers", desired.size()));
    }

    /**
     * RPC作业管理列表。与 /rpc/* 的业务同步接口分离，只扫描 RpcJob 类型的Quartz作业。
     */
    public Map<String, Object> searchJobs(Map<?, ?> param) {
        Scheduler scheduler = nodeService.scheduler();
        if (null == scheduler) return ApiUtil.result(1500, "调度服务未就绪", null);
        int page = ValidateUtil.filterInteger(param.get("page"), true, 1, null, 1);
        int pageSize = ValidateUtil.filterInteger(param.get("pageSize"), true, 1, 500, 15);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        String group = DPUtil.trim(DPUtil.parseString(param.get("group")));
        String app = DPUtil.trim(DPUtil.parseString(param.get("app")));
        String uri = DPUtil.trim(DPUtil.parseString(param.get("uri")));
        String state = DPUtil.trim(DPUtil.parseString(param.get("state")));
        String keyword = DPUtil.trim(DPUtil.parseString(param.get("keyword")));
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Integer> summary = new LinkedHashMap<>();
        summary.put("total", 0);
        summary.put("active", 0);
        summary.put("paused", 0);
        summary.put("partial", 0);
        summary.put("unscheduled", 0);
        try {
            for (JobKey jobKey : scheduler.getJobKeys(GroupMatcher.anyJobGroup())) {
                JobDetail detail = scheduler.getJobDetail(jobKey);
                if (null == detail || !RpcJob.class.getName().equals(detail.getJobClass().getName())) continue;
                Map<String, Object> item = describeJob(scheduler, detail);
                String itemState = DPUtil.parseString(item.get("state"));
                summary.put("total", summary.get("total") + 1);
                if (summary.containsKey(itemState.toLowerCase())) {
                    summary.put(itemState.toLowerCase(), summary.get(itemState.toLowerCase()) + 1);
                }
                if (!matches(item, "name", name) || !matches(item, "group", group)
                        || !matches(item, "app", app) || !matches(item, "uri", uri)) continue;
                if (!DPUtil.empty(state) && !state.equalsIgnoreCase(itemState)
                        && !("PAUSED".equalsIgnoreCase(state) && "PARTIAL".equalsIgnoreCase(itemState))) continue;
                if (!DPUtil.empty(keyword) && !containsKeyword(item, keyword)) continue;
                rows.add(item);
            }
        } catch (Exception e) {
            return ApiUtil.result(5000, "获取RPC作业列表失败", e.getMessage());
        }
        rows.sort(Comparator.comparing((Map<String, Object> item) -> DPUtil.parseString(item.get("group")))
                .thenComparing(item -> DPUtil.parseString(item.get("name"))));
        int total = rows.size();
        int from = Math.min((page - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("page", page);
        result.put("pageSize", pageSize);
        result.put("total", total);
        result.put("rows", rows.subList(from, to));
        result.put("summary", summary);
        return ApiUtil.result(0, null, result);
    }

    private Map<String, Object> describeJob(Scheduler scheduler, JobDetail detail) throws SchedulerException {
        JobKey jobKey = detail.getKey();
        JobDataMap data = detail.getJobDataMap();
        List<Map<String, Object>> triggers = new ArrayList<>();
        List<String> expressions = new ArrayList<>();
        int paused = 0;
        Date nextFireTime = null;
        Date previousFireTime = null;
        for (Trigger trigger : scheduler.getTriggersOfJob(jobKey)) {
            Trigger.TriggerState triggerState = scheduler.getTriggerState(trigger.getKey());
            if (Trigger.TriggerState.PAUSED.equals(triggerState)) paused++;
            if (null != trigger.getNextFireTime()
                    && (null == nextFireTime || trigger.getNextFireTime().before(nextFireTime))) {
                nextFireTime = trigger.getNextFireTime();
            }
            if (null != trigger.getPreviousFireTime()
                    && (null == previousFireTime || trigger.getPreviousFireTime().after(previousFireTime))) {
                previousFireTime = trigger.getPreviousFireTime();
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", trigger.getKey().getName());
            item.put("group", trigger.getKey().getGroup());
            item.put("state", triggerState.name());
            item.put("description", trigger.getDescription());
            item.put("nextFireTime", trigger.getNextFireTime());
            item.put("previousFireTime", trigger.getPreviousFireTime());
            if (trigger instanceof CronTrigger) {
                String expression = ((CronTrigger) trigger).getCronExpression();
                item.put("expression", expression);
                expressions.add(expression);
            }
            triggers.add(item);
        }
        String state;
        if (triggers.isEmpty()) {
            state = "UNSCHEDULED";
        } else if (paused == triggers.size()) {
            state = "PAUSED";
        } else if (paused > 0) {
            state = "PARTIAL";
        } else {
            state = "ACTIVE";
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("schedule", scheduler.getSchedulerName());
        item.put("name", jobKey.getName());
        item.put("group", jobKey.getGroup());
        item.put("description", detail.getDescription());
        item.put("app", data.get("app"));
        item.put("uri", data.get("uri"));
        item.put("args", data.get("args"));
        item.put("arg", DPUtil.stringify(data.get("args")));
        item.put("expressions", expressions);
        item.put("triggers", triggers);
        item.put("triggerCount", triggers.size());
        item.put("state", state);
        item.put("nextFireTime", nextFireTime);
        item.put("previousFireTime", previousFireTime);
        return item;
    }

    private boolean matches(Map<String, Object> item, String property, String expected) {
        if (DPUtil.empty(expected)) return true;
        String value = DPUtil.parseString(item.get(property));
        return value.toLowerCase(Locale.ROOT).contains(expected.toLowerCase(Locale.ROOT));
    }

    private boolean containsKeyword(Map<String, Object> item, String keyword) {
        String lower = keyword.toLowerCase(Locale.ROOT);
        return matches(item, "name", keyword) || matches(item, "group", keyword)
                || matches(item, "app", keyword) || matches(item, "uri", keyword)
                || matches(item, "description", keyword) || lower.contains(
                DPUtil.parseString(item.get("state")).toLowerCase(Locale.ROOT));
    }

    public Map<String, Object> infoJob(Map<?, ?> param) {
        Scheduler scheduler = nodeService.scheduler();
        if (null == scheduler) return ApiUtil.result(1500, "调度服务未就绪", null);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        String group = DPUtil.trim(DPUtil.parseString(param.get("group")));
        if (DPUtil.empty(name)) return ApiUtil.result(1001, "作业名称不能为空", name);
        if (DPUtil.empty(group)) return ApiUtil.result(1002, "作业分组不能为空", group);
        JobKey jobKey = JobKey.jobKey(name, group);
        try {
            JobDetail detail = scheduler.getJobDetail(jobKey);
            if (null == detail || !RpcJob.class.getName().equals(detail.getJobClass().getName())) {
                return ApiUtil.result(1404, "RPC作业不存在", jobKey.toString());
            }
            return ApiUtil.result(0, null, describeJob(scheduler, detail));
        } catch (Exception e) {
            return ApiUtil.result(5000, "获取RPC作业详情失败", e.getMessage());
        }
    }

    public Map<String, Object> commandJob(Map<?, ?> param) {
        Scheduler scheduler = nodeService.scheduler();
        if (null == scheduler) return ApiUtil.result(1500, "调度服务未就绪", null);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        String group = DPUtil.trim(DPUtil.parseString(param.get("group")));
        String command = DPUtil.trim(DPUtil.parseString(param.get("command")));
        if (DPUtil.empty(name)) return ApiUtil.result(1001, "作业名称不能为空", name);
        if (DPUtil.empty(group)) return ApiUtil.result(1002, "作业分组不能为空", group);
        JobKey jobKey = JobKey.jobKey(name, group);
        try {
            JobDetail detail = scheduler.getJobDetail(jobKey);
            if (null == detail) return ApiUtil.result(1404, "RPC作业不存在", jobKey.toString());
            switch (command) {
                case "pause":
                    scheduler.pauseJob(jobKey);
                    break;
                case "resume":
                    scheduler.resumeJob(jobKey);
                    break;
                default:
                    return ApiUtil.result(1405, "操作指令暂不支持", command);
            }
            return ApiUtil.result(0, null, describeJob(scheduler, detail));
        } catch (Exception e) {
            return ApiUtil.result(5001, "维护RPC作业失败", e.getMessage());
        }
    }

    public Map<String, Object> trigger(Map<?, ?> param) {
        Scheduler scheduler = nodeService.scheduler();
        if (null == scheduler) return ApiUtil.result(1500, "调度服务未就绪", null);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        if (DPUtil.empty(name)) return ApiUtil.result(1001, "作业名称不能为空", name);
        String group = DPUtil.trim(DPUtil.parseString(param.get("group")));
        if (DPUtil.empty(group)) return ApiUtil.result(1002, "作业分组不能为空", group);
        JobKey jobKey = JobKey.jobKey(name, group);
        try {
            JobDetail detail = scheduler.getJobDetail(jobKey);
            if (null == detail) return ApiUtil.result(1404, "作业信息不存在", jobKey.toString());
            JobDataMap data = null;
            if (param.containsKey("args")) { // 手动触发时可覆盖本次调用的参数
                data = new JobDataMap();
                data.put("args", param.get("args"));
            }
            scheduler.triggerJob(jobKey, data);
            return ApiUtil.result(0, null, DPUtil.buildMap("jobKey", jobKey.toString()));
        } catch (Exception e) {
            return ApiUtil.result(5003, "触发作业失败", e.getMessage());
        }
    }

    public Map<String, Object> delete(Map<?, ?> param) {
        Scheduler scheduler = nodeService.scheduler();
        if (null == scheduler) return ApiUtil.result(1500, "调度服务未就绪", null);
        Object value = param.get("jobs");
        if (!(value instanceof List<?>)) return ApiUtil.result(1001, "作业列表不能为空", value);
        List<String> failures = new ArrayList<>();
        int deleted = 0;
        for (Object item : (List<?>) value) {
            if (!(item instanceof Map<?, ?>)) continue;
            Map<?, ?> job = (Map<?, ?>) item;
            String name = DPUtil.trim(DPUtil.parseString(job.get("name")));
            String group = DPUtil.trim(DPUtil.parseString(job.get("group")));
            if (DPUtil.empty(name) || DPUtil.empty(group)) {
                failures.add(String.valueOf(item));
                continue;
            }
            JobKey jobKey = JobKey.jobKey(name, group);
            try {
                if (scheduler.deleteJob(jobKey)) {
                    deleted++;
                } else {
                    failures.add(jobKey.toString());
                }
            } catch (Exception e) {
                failures.add(jobKey + "：" + e.getMessage());
            }
        }
        return ApiUtil.result(0, null, DPUtil.buildMap("deleted", deleted, "failures", failures));
    }

    public Map<String, Object> invoke(Map<?, ?> param, String schedule, String jobName, String jobGroup,
                                      String triggerName, String triggerGroup) {
        long requestTime = System.currentTimeMillis();
        String app = DPUtil.trim(DPUtil.parseString(param.get("app")));
        String uri = DPUtil.trim(DPUtil.parseString(param.get("uri")));
        String requestBody = DPUtil.stringify(param.get("args"));
        RpcLog rpcLog = RpcLog.builder()
                .schedule(schedule)
                .jobName(jobName).jobGroup(jobGroup)
                .triggerName(triggerName).triggerGroup(triggerGroup)
                .app(app).uri(uri)
                .requestHeaders("")
                .requestBody(requestBody)
                .responseHeaders("")
                .status(0)
                .responseBody("")
                .state(RpcLog.State.RUNNING.name())
                .message("")
                .requestTime(requestTime)
                .responseTime(0L)
                .duration(0L)
                .build();
        rpcLog = rpcLogDao.save(rpcLog);
        long responseTime = requestTime;
        try {
            String url = resolveUrl(app, uri);
            HttpPost post = new HttpPost(url);
            post.setConfig(RequestConfig.custom()
                    .setConnectTimeout(30000)
                    .setSocketTimeout(30 * 60 * 1000)
                    .setConnectionRequestTimeout(30 * 60 * 1000)
                    .build());
            post.setHeader("Content-Type", "application/json;charset=UTF-8");
            Map<String, String> headers = FeignInterceptor.headers(null, environment);
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                post.setHeader(entry.getKey(), entry.getValue());
            }
            if (!DPUtil.empty(requestBody)) {
                post.setEntity(new StringEntity(requestBody, StandardCharsets.UTF_8));
            }
            rpcLog.setRequestHeaders(headers(post.getAllHeaders()));
            try (CloseableHttpResponse response = client.execute(post)) {
                responseTime = System.currentTimeMillis();
                int status = response.getStatusLine().getStatusCode();
                String body = null == response.getEntity() ? "" :
                        new String(response.getEntity().getContent().readAllBytes(), StandardCharsets.UTF_8);
                rpcLog.setStatus(status);
                rpcLog.setResponseHeaders(headers(response.getAllHeaders()));
                rpcLog.setResponseBody(body);
                boolean succeed = status >= 200 && status < 300;
                String message = response.getStatusLine().getReasonPhrase();
                if (succeed) {
                    // 业务型接口始终返回HTTP 200，需按响应体中的code判定成败
                    JsonNode payload = DPUtil.parseJSON(body);
                    if (null != payload && payload.isObject() && payload.has(ApiUtil.FIELD_CODE)) {
                        int code = payload.path(ApiUtil.FIELD_CODE).asInt();
                        if (0 != code) {
                            succeed = false;
                            String text = payload.path(ApiUtil.FIELD_MSG).asText();
                            message = DPUtil.empty(text) ? "响应码：" + code : text;
                        }
                    }
                }
                rpcLog.setState(succeed ? RpcLog.State.SUCCEED.name() : RpcLog.State.FAILED.name());
                rpcLog.setMessage(message);
            }
        } catch (Exception e) {
            responseTime = System.currentTimeMillis();
            rpcLog.setState(RpcLog.State.FAILED.name());
            rpcLog.setMessage(e.getMessage());
        }
        rpcLog.setResponseTime(responseTime);
        rpcLog.setDuration(responseTime - requestTime);
        rpcLogDao.save(rpcLog);
        return RpcLog.State.SUCCEED.name().equals(rpcLog.getState())
                ? ApiUtil.result(0, null, rpcLog)
                : ApiUtil.result(5001, "RPC调用失败", rpcLog.getMessage());
    }

    private String resolveUrl(String app, String uri) {
        String rest = environment.getProperty(String.format("rpc.%s.rest", app).toLowerCase());
        if (DPUtil.empty(rest)) throw new RuntimeException("应用地址未配置：" + app);
        if (!rest.endsWith("/")) rest += "/";
        if (uri.startsWith("/")) uri = uri.substring(1);
        return rest + uri;
    }

    private String headers(Header[] headers) {
        Map<String, String> result = new LinkedHashMap<>();
        if (null == headers) return "{}";
        for (Header header : headers) {
            result.put(header.getName(), header.getValue());
        }
        return DPUtil.stringify(result);
    }

}
