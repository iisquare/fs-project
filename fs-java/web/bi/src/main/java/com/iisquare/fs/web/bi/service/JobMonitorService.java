package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.jpa.util.JPAUtil;
import com.iisquare.fs.base.web.util.RpcUtil;
import com.iisquare.fs.web.bi.dao.DiagramDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.core.rpc.FlinkRpc;
import com.iisquare.fs.web.core.rpc.SparkRpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 作业运行状态监控服务。
 *
 * 周期性轮询运行中作业的远程状态，更新本地作业记录；作业失败时发送预警，并按配置自动重新提交。
 */
@Service
public class JobMonitorService {

    private static final Logger log = LoggerFactory.getLogger(JobMonitorService.class);
    private static final String STAGE_STATUS_SYNC_FAILED = "STATUS_SYNC_FAILED";
    private static final String STAGE_SUBMIT_TIMEOUT = "SUBMIT_TIMEOUT";
    private static final long MIN_SYNC_INTERVAL = 3000L;

    @Autowired
    JobService jobService;
    @Autowired
    DeploymentService deploymentService;
    @Autowired
    ClusterService clusterService;
    @Autowired
    DiagramDao diagramDao;
    @Autowired
    AlarmService alarmService;
    @Autowired
    DAGService dagService;
    @Autowired
    SparkRpc sparkRpc;
    @Autowired
    FlinkRpc flinkRpc;

    @Value("${fs.bi.monitor.enabled:true}")
    private boolean enabled;

    @Value("${fs.bi.monitor.submitTimeout:300000}")
    private long submitTimeout;

    private final Map<Integer, Long> lastSync = new ConcurrentHashMap<>();
    private final Map<Integer, Object> pollingLocks = new ConcurrentHashMap<>();

    @Scheduled(fixedDelayString = "${fs.bi.monitor.interval:60000}", initialDelayString = "${fs.bi.monitor.initialDelay:30000}")
    public void monitor() {
        if (!enabled) return;
        for (Deployment deployment : deploymentService.managed()) {
            Job active = null;
            if (null != deployment.getActiveJobId() && deployment.getActiveJobId() > 0) {
                active = jobService.info(deployment.getActiveJobId());
            }
            if (null == active && null != deployment.getLastJobId() && deployment.getLastJobId() > 0) {
                active = jobService.info(deployment.getLastJobId());
            }
            if (null == active) continue;
            try {
                if (isActive(active.getState())) {
                    poll(active);
                } else if (recoverable(active)) {
                    autoRecover(active);
                }
            } catch (Exception e) {
                log.warn("[bi-job-monitor] 管控部署{}运行{}处理异常：{}",
                        deployment.getId(), active.getId(), e.getMessage());
            }
        }
        // 流式运行已经由管控部署逐项处理；这里只保留批处理的状态跟踪。
        for (Job job : jobService.runningNonStream()) {
            try {
                poll(job);
            } catch (Exception e) {
                log.warn("[bi-job-monitor] 作业{}监控异常：{}", job.getId(), e.getMessage());
                try {
                    recordSyncFailure(job, exceptionMessage(e), null);
                } catch (Exception ignored) {
                    log.warn("[bi-job-monitor] 作业{}同步异常记录失败", job.getId());
                }
            }
        }
    }

    /**
     * 只有仍在管控列表中的流式运行才进入恢复循环。FINISHED 对长期流任务等同于
     * 异常退出；CANCELLED 由用户手动停止，部署已移出管控，不会进入这里。
     */
    private boolean recoverable(Job job) {
        if (null == job || !"stream".equals(job.getModel())) return false;
        if (Job.STATE_FAILED.equals(job.getState())
                || Job.STATE_LOST.equals(job.getState())
                || Job.STATE_CANCELLED.equals(job.getState())
                || Job.STATE_FINISHED.equals(job.getState())) {
            JsonNode alarm = DPUtil.parseJSON(job.getAlarm());
            return null == alarm || !alarm.isObject()
                    || !"JOB_RECOVER_EXHAUSTED".equals(alarm.path("stage").asText(""));
        }
        return false;
    }

    public void poll(Job job) {
        poll(job, false);
    }

    /**
     * 页面主动同步。只对当前页正在运行的作业查询远程状态，并做短间隔节流，
     * 避免自动刷新与后台定时监控同时重复请求集群。
     */
    public Map<String, Object> syncJobs(List<Integer> ids) {
        ObjectNode data = DPUtil.objectNode();
        ArrayNode jobs = data.putArray("jobs");
        Set<Integer> distinctIds = new LinkedHashSet<>(null == ids ? List.of() : ids);
        int checked = 0;
        int failed = 0;
        for (Integer id : distinctIds) {
            if (checked >= 50) {
                data.put("truncated", true);
                break;
            }
            if (null == id || id < 1) continue;
            Job job = jobService.info(id);
            if (null == job || !isActive(job.getState())) continue;
            if (!deploymentService.managed(job)) continue;
            checked++;
            try {
                poll(job, true);
            } catch (Exception e) {
                failed++;
                log.warn("[bi-job-monitor] 作业{}主动同步异常：{}", job.getId(), e.getMessage());
                recordSyncFailure(job, exceptionMessage(e), null);
            }
            ObjectNode row = jobs.addObject();
            row.put("id", job.getId());
            row.put("state", job.getState());
            row.put("updatedTime", job.getUpdatedTime());
        }
        data.put("checked", checked);
        data.put("failed", failed);
        data.put("syncedAt", System.currentTimeMillis());
        return ApiUtil.result(0, null, data);
    }

    private void poll(Job job, boolean throttled) {
        if (!isActive(job.getState())) return;
        long now = System.currentTimeMillis();
        if (throttled) {
            Long previous = lastSync.get(job.getId());
            if (null != previous && now - previous < MIN_SYNC_INTERVAL) return;
            lastSync.put(job.getId(), now);
        }
        Object lock = pollingLocks.computeIfAbsent(job.getId(), key -> new Object());
        synchronized (lock) {
            try {
                pollNow(job);
            } finally {
                if (!isActive(job.getState())) {
                    lastSync.remove(job.getId());
                    pollingLocks.remove(job.getId());
                }
            }
        }
    }

    private void pollNow(Job job) {
        // 修复历史数据：旧版本成功回填调试输出后仍保留 SUBMITTING，可用已有输出直接判定完成。
        if (Job.TRIGGER_DEBUG.equals(job.getTriggerType()) && recoverDebugged(job)) return;
        if (DPUtil.empty(job.getJobId())) {
            long started = null != job.getStartTime() && job.getStartTime() > 0L
                    ? job.getStartTime() : (null == job.getCreatedTime() ? 0L : job.getCreatedTime());
            if (started > 0L && System.currentTimeMillis() - started > submitTimeout) {
                String message = String.format(
                        "作业[%s]提交超时：超过%d分钟仍未获取远程作业标识，请检查集群连接与提交日志",
                        job.getName(), Math.max(1L, submitTimeout / 60000L));
                jobService.failed(job, message);
                ObjectNode alarm = alarmService.alarm(job, STAGE_SUBMIT_TIMEOUT, message);
                job.setAlarm(DPUtil.stringify(alarm));
                job.setNotified(1);
                jobService.save(job);
                deploymentService.touch(job, message);
            }
            return;
        }

        RemoteStatus remote = queryState(job);
        if (!remote.succeeded()) {
            recordSyncFailure(job, remote.message(), remote.detail());
            return;
        }
        String state = jobService.mapState(remote.state());
        if (Job.STATE_UNKNOWN.equals(state)) {
            String message = DPUtil.empty(remote.message())
                    ? "远程服务返回了无法识别的作业状态：" + remote.state()
                    : remote.message();
            recordSyncFailure(job, message, remote.detail());
            return;
        }

        String result = DPUtil.stringify(remote.detail());
        applyCheckpoint(job, remote.detail());
        if (state.equals(job.getState())) {
            if (hasSyncFailure(job)) job.setAlarm("");
            job.setResult(result);
            job.setSyncedTime(System.currentTimeMillis());
            jobService.save(job);
            deploymentService.touch(job, "");
            return;
        }

        if (hasSyncFailure(job)) job.setAlarm("");
        jobService.state(job, state, null, result);
        deploymentService.touch(job, "");
        boolean streamExited = Job.STATE_FINISHED.equals(state)
                && "stream".equals(job.getModel())
                && deploymentService.desiredRunning(job);
        if (Job.STATE_FAILED.equals(state) || Job.STATE_LOST.equals(state) || streamExited) {
            String stage = Job.STATE_LOST.equals(state) ? "JOB_LOST"
                    : streamExited ? "JOB_EXITED" : "JOB_FAILED";
            String outcome = Job.STATE_LOST.equals(state) ? "远程实例已丢失"
                    : streamExited ? "长期流任务已异常退出" : "运行失败";
            String message = DPUtil.empty(remote.message())
                    ? String.format("作业[%s]%s，远程状态：%s", job.getName(), outcome, remote.state())
                    : String.format("作业[%s]%s：%s", job.getName(), outcome, remote.message());
            ObjectNode alarm = alarmService.alarm(job, stage, message);
            job.setAlarm(DPUtil.stringify(alarm));
            job.setNotified(1);
            jobService.save(job);
            deploymentService.touch(job, message);
            autoRecover(job);
        }
    }

    private boolean recoverDebugged(Job job) {
        JsonNode outputs = DPUtil.parseJSON(job.getOutputs());
        if (null == outputs || outputs.isNull() || outputs.isMissingNode()) return false;
        if (outputs.isContainerNode() && outputs.isEmpty()) return false;
        jobService.debugged(job, outputs);
        return true;
    }

    /**
     * 自动恢复：按流程配置重新提交失败作业，超过最大重试次数后不再自动恢复
     */
    public Map<String, Object> autoRecover(Job job) {
        if (null != job.getDeploymentId() && !deploymentService.desiredRunning(job)) {
            return ApiUtil.result(1007, "部署已停止，不执行自动恢复", job.getId());
        }
        boolean managedStream = "stream".equals(job.getModel())
                && null != job.getDeploymentId() && job.getDeploymentId() > 0;
        if (!managedStream && (null == job.getAutoRecover() || 1 != job.getAutoRecover())) {
            return ApiUtil.result(1001, "未启用自动恢复", job.getId());
        }
        Diagram diagram = JPAUtil.findById(diagramDao, job.getDiagramId(), Diagram.class);
        if (null == diagram || null == diagram.getStatus() || 1 != diagram.getStatus()) {
            return ApiUtil.result(1002, "流程已禁用或不存在，停止自动恢复", job.getDiagramId());
        }
        if (!managedStream && (null == diagram.getAutoRecover() || 1 != diagram.getAutoRecover())) {
            return ApiUtil.result(1002, "流程未启用自动恢复", job.getDiagramId());
        }
        int maxRetry = null == diagram.getMaxRetry() ? 0 : diagram.getMaxRetry();
        int retry = null == job.getRetry() ? 0 : job.getRetry();
        if (retry >= maxRetry) {
            String message = maxRetry < 1
                    ? String.format("作业[%s]运行失败，最大重试次数为0，不自动恢复，请人工处理", job.getName())
                    : String.format("作业[%s]自动恢复次数已达上限%d次，停止自动恢复", job.getName(), maxRetry);
            ObjectNode alarm = alarmService.alarm(job, "JOB_RECOVER_EXHAUSTED", message);
            job.setAlarm(DPUtil.stringify(alarm));
            job.setNotified(1);
            jobService.save(job);
            deploymentService.touch(job, message);
            return ApiUtil.result(1003, "自动恢复次数已达上限", retry);
        }
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("clusterId", job.getClusterId());
        if (!DPUtil.empty(job.getCheckpointPath())) {
            options.put("checkpointPath", job.getCheckpointPath());
        }
        Map<String, Object> result = dagService.restore(
                job.getId(), options, null, Job.TRIGGER_RECOVER);
        Object newJobId = result.get("job");
        if (null != newJobId) {
            Job recover = jobService.info(DPUtil.parseInt(newJobId));
            if (null != recover) {
                recover.setRetry(retry + 1);
                recover.setAutoRecover(job.getAutoRecover());
                jobService.save(recover);
            }
        }
        if (!ApiUtil.succeed(result)) {
            deploymentService.touch(job, ApiUtil.message(result));
        }
        return result;
    }

    /**
     * 按需读取 Spark Driver 或 Flink JobManager/TaskManager 日志。日志内容不回写作业记录，
     * 避免把大体积、可能包含运行参数的内容长期保存在数据库中。
     */
    public Map<String, Object> logs(Integer id, String logType, Integer byteLength) {
        Job job = jobService.info(id);
        if (null == job) return ApiUtil.result(404, "作业记录不存在", id);
        if (DPUtil.empty(job.getJobId())) {
            return ApiUtil.result(1005, "作业尚未获取远程标识，暂时无法读取日志", id);
        }
        if (null == job.getClusterId() || job.getClusterId() < 1) {
            return ApiUtil.result(1006, "本地作业不支持读取远程运行日志", id);
        }
        Cluster cluster = clusterService.info(job.getClusterId());
        if (null == cluster) {
            return ApiUtil.result(1007, "计算集群不存在或已删除", job.getClusterId());
        }
        ObjectNode content = dagService.clusterNode(cluster, job.getEngine());
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("content", content);
        params.put("jobId", job.getJobId());
        params.put("logType", logType);
        params.put("byteLength", null == byteLength ? 102400 : byteLength);
        if ("flink".equals(job.getEngine())) {
            return RpcUtil.result(flinkRpc.post("/bi/job/log", params));
        }
        if ("spark".equals(job.getEngine())) {
            return RpcUtil.result(sparkRpc.post("/bi/job/log", params));
        }
        return ApiUtil.result(1004, "当前作业引擎不支持读取运行日志", job.getEngine());
    }

    private RemoteStatus queryState(Job job) {
        Cluster cluster = job.getClusterId() != null && job.getClusterId() > 0
                ? clusterService.info(job.getClusterId()) : null;
        if (job.getClusterId() != null && job.getClusterId() > 0 && null == cluster) {
            return RemoteStatus.error("计算集群不存在或已删除，无法同步运行状态");
        }
        ObjectNode content = dagService.clusterNode(cluster, job.getEngine());
        Map<String, Object> result;
        if ("flink".equals(job.getEngine())) {
            result = RpcUtil.result(flinkRpc.post("/bi/job/status",
                    DPUtil.buildMap("content", content, "jobId", job.getJobId())));
        } else {
            result = RpcUtil.result(sparkRpc.post("/bi/job/status",
                    DPUtil.buildMap("content", content, "jobId", job.getJobId())));
        }
        if (!ApiUtil.succeed(result)) {
            JsonNode detail = DPUtil.toJSON(ApiUtil.data(result, Object.class));
            String message = ApiUtil.message(result);
            if (DPUtil.empty(message)) message = "查询远程作业状态失败";
            return RemoteStatus.error(message, detail);
        }
        JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
        String state = data.at("/driverState").asText("");
        if (DPUtil.empty(state)) state = data.at("/state").asText("");
        if (DPUtil.empty(state)) {
            return RemoteStatus.error("远程服务未返回作业状态", data);
        }
        return RemoteStatus.success(state, remoteMessage(data), data);
    }

    private void recordSyncFailure(Job job, String message, JsonNode detail) {
        if (DPUtil.empty(message)) message = "状态同步失败，请检查计算集群连接";
        if (isAlarm(job, STAGE_STATUS_SYNC_FAILED, message)) {
            deploymentService.touch(job, message);
            return;
        }
        ObjectNode alarm = alarmService.alarm(job, STAGE_STATUS_SYNC_FAILED, message);
        if (null != detail && !detail.isNull() && !detail.isMissingNode()) {
            alarm.set("detail", detail);
            job.setResult(DPUtil.stringify(detail));
        }
        job.setAlarm(DPUtil.stringify(alarm));
        jobService.save(job);
        deploymentService.touch(job, message);
    }

    private void applyCheckpoint(Job job, JsonNode detail) {
        if (null == detail || !detail.isObject()) return;
        String path = DPUtil.trim(detail.path("checkpointPath").asText(""));
        if (DPUtil.empty(path)) {
            JsonNode checkpoint = detail.path("checkpoint");
            path = checkpoint.isObject()
                    ? DPUtil.trim(checkpoint.path("path").asText("")) : "";
        }
        if (!DPUtil.empty(path)) job.setCheckpointPath(path);
        long time = detail.path("checkpointTime").asLong(0L);
        if (time < 1L) time = detail.at("/checkpoint/time").asLong(0L);
        if (time > 0L) job.setCheckpointTime(time);
    }

    private boolean hasSyncFailure(Job job) {
        JsonNode alarm = DPUtil.parseJSON(job.getAlarm());
        return null != alarm && alarm.isObject()
                && STAGE_STATUS_SYNC_FAILED.equals(alarm.path("stage").asText(""));
    }

    private boolean isAlarm(Job job, String stage, String message) {
        JsonNode alarm = DPUtil.parseJSON(job.getAlarm());
        return null != alarm && alarm.isObject()
                && stage.equals(alarm.path("stage").asText(""))
                && message.equals(alarm.path("message").asText(""));
    }

    private String remoteMessage(JsonNode data) {
        if (null == data || data.isNull()) return "";
        for (String field : new String[]{"message", "exception", "error", "reason", "root-cause"}) {
            String text = data.path(field).asText("");
            if (!DPUtil.empty(text)) return text;
        }
        String rootCause = data.at("/exception/root-cause").asText("");
        if (!DPUtil.empty(rootCause)) return rootCause;
        return "";
    }

    private String exceptionMessage(Exception e) {
        String message = DPUtil.trim(e.getMessage());
        return DPUtil.empty(message) ? e.getClass().getSimpleName() : message;
    }

    private boolean isActive(String state) {
        return jobService.isActive(state);
    }

    private static final class RemoteStatus {
        private final boolean succeeded;
        private final String state;
        private final String message;
        private final JsonNode detail;

        private RemoteStatus(boolean succeeded, String state, String message, JsonNode detail) {
            this.succeeded = succeeded;
            this.state = null == state ? "" : state;
            this.message = null == message ? "" : message;
            this.detail = null == detail ? DPUtil.objectNode() : detail;
        }

        static RemoteStatus success(String state, String message, JsonNode detail) {
            return new RemoteStatus(true, state, message, detail);
        }

        static RemoteStatus error(String message) {
            return error(message, DPUtil.objectNode());
        }

        static RemoteStatus error(String message, JsonNode detail) {
            return new RemoteStatus(false, "", message, detail);
        }

        boolean succeeded() {
            return succeeded;
        }

        String state() {
            return state;
        }

        String message() {
            return message;
        }

        JsonNode detail() {
            return detail;
        }
    }

}
