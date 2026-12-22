package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ValidateUtil;
import com.iisquare.fs.base.jpa.mvc.JPAServiceBase;
import com.iisquare.fs.web.bi.dao.ClusterDao;
import com.iisquare.fs.web.bi.dao.DeploymentDao;
import com.iisquare.fs.web.bi.dao.JobDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;

@Service
public class JobService extends JPAServiceBase {

    @Autowired
    JobDao jobDao;
    @Autowired
    DeploymentDao deploymentDao;
    @Autowired
    ClusterDao clusterDao;
    @Autowired
    DefaultRbacService rbacService;

    @Value("${fs.bi.monitor.staleTimeout:180000}")
    long staleTimeout = 180000L;

    @Override
    public Map<String, String> sorts() {
        Map<String, String> sorts = new LinkedHashMap<>();
        sorts.put("id", "desc");
        sorts.put("startTime", "desc");
        sorts.put("state", "asc");
        return sorts;
    }

    public Map<String, String> states() {
        Map<String, String> states = new LinkedHashMap<>();
        states.put(Job.STATE_SUBMITTING, "提交中");
        states.put(Job.STATE_RUNNING, "运行中");
        states.put(Job.STATE_PAUSED, "已暂停");
        states.put(Job.STATE_RECOVERING, "恢复中");
        states.put(Job.STATE_FINISHED, "已完成");
        states.put(Job.STATE_FAILED, "已失败");
        states.put(Job.STATE_CANCELLED, "已取消");
        states.put(Job.STATE_LOST, "实例丢失");
        states.put(Job.STATE_UNKNOWN, "未知");
        return states;
    }

    public Map<String, String> triggers() {
        Map<String, String> triggers = new LinkedHashMap<>();
        triggers.put(Job.TRIGGER_MANUAL, "手动运行");
        triggers.put(Job.TRIGGER_SCHEDULE, "定时调度");
        triggers.put(Job.TRIGGER_DEBUG, "节点调试");
        triggers.put(Job.TRIGGER_RECOVER, "恢复");
        return triggers;
    }

    public Map<String, String> engines() {
        Map<String, String> engines = new LinkedHashMap<>();
        engines.put("spark", "Apache Spark");
        engines.put("flink", "Apache Flink");
        return engines;
    }

    public Map<String, String> models() {
        Map<String, String> models = new LinkedHashMap<>();
        models.put("batch", "批量处理");
        models.put("stream", "流式计算");
        return models;
    }

    public Job info(Integer id) {
        return info(jobDao, id);
    }

    public ObjectNode search(Map<String, Object> param, Map<?, ?> args) {
        ObjectNode result = search(jobDao, param, (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (!DPUtil.empty(param.get("diagramId"))) {
                predicates.add(cb.equal(root.get("diagramId"), DPUtil.parseInt(param.get("diagramId"))));
            }
            if (!DPUtil.empty(param.get("clusterId"))) {
                predicates.add(cb.equal(root.get("clusterId"), DPUtil.parseInt(param.get("clusterId"))));
            }
            if (!DPUtil.empty(param.get("engine"))) {
                predicates.add(cb.equal(root.get("engine"), DPUtil.parseString(param.get("engine"))));
            }
            if (!DPUtil.empty(param.get("model"))) {
                predicates.add(cb.equal(root.get("model"), DPUtil.parseString(param.get("model"))));
            }
            if (!DPUtil.empty(param.get("state"))) {
                Set<String> states = resolveStates(param.get("state"));
                if (!states.isEmpty()) {
                    if (states.size() == 1) {
                        predicates.add(cb.equal(root.get("state"), states.iterator().next()));
                    } else {
                        predicates.add(root.get("state").in(states));
                    }
                }
            }
            if (!DPUtil.empty(param.get("triggerType"))) {
                predicates.add(cb.equal(root.get("triggerType"), DPUtil.parseString(param.get("triggerType"))));
            }
            if (!DPUtil.empty(param.get("name"))) {
                predicates.add(cb.like(root.get("name"), "%" + DPUtil.trim(DPUtil.parseString(param.get("name"))) + "%"));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }, Sort.by(Sort.Order.desc("id")), sorts().keySet());
        JsonNode rows = format(ApiUtil.rows(result));
        if (!DPUtil.empty(args.get("withUserInfo"))) {
            rbacService.fillUserInfo(rows, "createdUid", "updatedUid");
        }
        if (!DPUtil.empty(args.get("withStateText"))) {
            DPUtil.fillValues(rows, "state", "stateText", states());
            DPUtil.fillValues(rows, "triggerType", "triggerTypeText", triggers());
            DPUtil.fillValues(rows, "engine", "engineText", engines());
            DPUtil.fillValues(rows, "model", "modelText", models());
        }
        result.set("summary", summary());
        return result;
    }

    public JsonNode format(JsonNode rows) {
        for (JsonNode row : rows) {
            formatJob((ObjectNode) row);
        }
        return rows;
    }

    /**
     * 补齐页面直接可用的展示字段。原始 alarm/result 保留，便于排查时查看完整远程返回。
     */
    public ObjectNode formatJob(ObjectNode node) {
        node.replace("result", DPUtil.parseJSON(node.at("/result").asText()));
        node.replace("outputs", DPUtil.parseJSON(node.at("/outputs").asText()));
        String state = node.path("state").asText("");
        String alarmText = "";
        String alarmStage = "";
        long alarmTime = 0L;
        JsonNode alarm = DPUtil.parseJSON(node.path("alarm").asText(""));
        if (null != alarm && alarm.isObject()) {
            alarmText = firstText(alarm, "message", "error", "reason");
            alarmStage = alarm.path("stage").asText("");
            alarmTime = alarm.path("time").asLong(0L);
        } else if (null != alarm && alarm.isTextual()) {
            alarmText = alarm.asText("");
        }
        if (DPUtil.empty(alarmText)) {
            JsonNode result = node.get("result");
            alarmText = firstText(result, "message", "exception", "error", "reason");
        }
        if (DPUtil.empty(alarmText)) {
            switch (state) {
                case Job.STATE_SUBMITTING:
                    alarmText = "正在提交至计算集群";
                    break;
                case Job.STATE_RUNNING:
                    alarmText = "远程作业运行中，状态将自动同步";
                    break;
                case Job.STATE_PAUSED:
                    alarmText = "远程作业已暂停，可从最近检查点恢复";
                    break;
                case Job.STATE_RECOVERING:
                    alarmText = "正在从历史快照和检查点恢复作业";
                    break;
                case Job.STATE_FINISHED:
                    alarmText = "作业执行完成";
                    break;
                case Job.STATE_FAILED:
                    alarmText = "作业执行失败，请查看远程诊断信息";
                    break;
                case Job.STATE_CANCELLED:
                    alarmText = "作业已取消";
                    break;
                case Job.STATE_LOST:
                    alarmText = "远程实例已不存在，等待按恢复策略重新部署";
                    break;
                case Job.STATE_UNKNOWN:
                    alarmText = "暂时无法确认远程作业状态";
                    break;
                default:
                    break;
            }
        }
        node.put("alarmText", alarmText);
        node.put("alarmStage", alarmStage);
        node.put("alarmTime", alarmTime);
        node.put("messageText", alarmText);
        node.put("remoteState", firstText(node.get("result"), "driverState", "state"));
        long syncedTime = node.path("syncedTime").asLong(0L);
        String health = jobHealth(state, alarmStage, syncedTime);
        long syncAge = syncedTime > 0L
                ? Math.max(0L, System.currentTimeMillis() - syncedTime) : -1L;
        node.put("health", health);
        node.put("healthText", healthText(health));
        node.put("syncAgeMs", syncAge);
        long startTime = node.path("startTime").asLong(0L);
        long endTime = node.path("endTime").asLong(0L);
        if (startTime > 0L) {
            if (endTime <= 0L && isTerminal(state)) endTime = node.path("updatedTime").asLong(startTime);
            if (endTime <= 0L) endTime = System.currentTimeMillis();
            node.put("durationMs", Math.max(0L, endTime - startTime));
        } else {
            node.put("durationMs", 0L);
        }
        return node;
    }

    static Set<String> resolveStates(Object rawStates) {
        Set<String> states = new LinkedHashSet<>();
        for (String value : DPUtil.parseStringList(rawStates)) {
            String state = value.trim();
            if (state.isEmpty()) continue;
            if ("ACTIVE".equalsIgnoreCase(state)) {
                states.addAll(Arrays.asList(
                        Job.STATE_SUBMITTING, Job.STATE_RUNNING,
                        Job.STATE_PAUSED, Job.STATE_RECOVERING));
            } else {
                states.add(state);
            }
        }
        return states;
    }

    private Map<Integer, String> deletionProtection(Collection<Integer> ids, List<Job> jobs) {
        Map<Integer, String> reasons = new LinkedHashMap<>();
        if (null == ids || ids.isEmpty()) return reasons;
        List<Integer> values = new ArrayList<>(ids);
        for (Job job : jobs) {
            if (isActive(job.getState())) {
                appendReason(reasons, job.getId(), "运行中的作业不可清理");
            }
        }
        List<Deployment> deployments = deploymentDao.findAllByActiveJobIdInOrLastJobIdIn(
                values, values);
        for (Deployment deployment : deployments) {
            // 已手动移出管控的 Deployment 不再占用历史清理保护；活动运行仍由状态检查保护。
            if (!Deployment.DESIRED_RUNNING.equals(deployment.getDesiredState())) continue;
            if (null != deployment.getActiveJobId() && deployment.getActiveJobId() > 0) {
                appendReason(reasons, deployment.getActiveJobId(), "当前管控运行不可清理");
            }
            if (null != deployment.getLastJobId() && deployment.getLastJobId() > 0) {
                appendReason(reasons, deployment.getLastJobId(), "管控任务最近运行，需保留恢复来源");
            }
        }
        return reasons;
    }

    private void appendReason(Map<Integer, String> reasons, Integer id, String reason) {
        if (null == id || id < 1) return;
        String previous = reasons.get(id);
        if (DPUtil.empty(previous)) {
            reasons.put(id, reason);
        } else if (!previous.contains(reason)) {
            reasons.put(id, previous + "；" + reason);
        }
    }

    private String jobHealth(String state, String alarmStage, long syncedTime) {
        if (Job.STATE_LOST.equals(state)) return "LOST";
        if (Job.STATE_FAILED.equals(state) || "JOB_FAILED".equals(alarmStage)) return "FAILED";
        if (Job.STATE_CANCELLED.equals(state)) return "STOPPED";
        if (Job.STATE_FINISHED.equals(state)) return "FINISHED";
        if (Job.STATE_PAUSED.equals(state)) return "PAUSED";
        if (Job.STATE_RECOVERING.equals(state)) return "RECOVERING";
        if (Job.STATE_UNKNOWN.equals(state)) return "UNKNOWN";
        if (isActive(state)) {
            if ("STATUS_SYNC_FAILED".equals(alarmStage)) return "STALE";
            if (syncedTime < 1L || System.currentTimeMillis() - syncedTime > staleTimeout) {
                return "STALE";
            }
            if (Job.STATE_SUBMITTING.equals(state)) return "STARTING";
            return "HEALTHY";
        }
        return "UNKNOWN";
    }

    private String healthText(String health) {
        switch (health) {
            case "HEALTHY": return "健康";
            case "STARTING": return "启动中";
            case "RECOVERING": return "恢复中";
            case "PAUSED": return "已暂停";
            case "FINISHED": return "已完成";
            case "EXITED": return "已退出";
            case "FAILED": return "失败";
            case "STOPPED": return "已停止";
            case "LOST": return "实例丢失";
            case "STALE": return "状态待同步";
            default: return "未知";
        }
    }

    private String firstText(JsonNode node, String... fields) {
        if (null == node || node.isNull()) return "";
        for (String field : fields) {
            String text = node.path(field).asText("");
            if (!DPUtil.empty(text)) return text;
        }
        return "";
    }

    /**
     * 页面概览使用全量计数，不受当前分页和筛选条件影响。
     */
    public ObjectNode summary() {
        ObjectNode summary = DPUtil.objectNode();
        long submitting = jobDao.countByState(Job.STATE_SUBMITTING);
        long running = jobDao.countByState(Job.STATE_RUNNING);
        long paused = jobDao.countByState(Job.STATE_PAUSED);
        long recovering = jobDao.countByState(Job.STATE_RECOVERING);
        long finished = jobDao.countByState(Job.STATE_FINISHED);
        long failed = jobDao.countByState(Job.STATE_FAILED);
        long cancelled = jobDao.countByState(Job.STATE_CANCELLED);
        long lost = jobDao.countByState(Job.STATE_LOST);
        summary.put("total", jobDao.count());
        summary.put("submitting", submitting);
        summary.put("running", running);
        summary.put("paused", paused);
        summary.put("recovering", recovering);
        summary.put("active", submitting + running + paused + recovering);
        summary.put("finished", finished);
        summary.put("failed", failed);
        summary.put("cancelled", cancelled);
        summary.put("lost", lost);
        return summary;
    }

    /**
     * 以稳定部署为单位汇总流任务健康度。运行历史仍由 list 返回，这里只展示每个
     * Deployment 当前最值得关注的运行实例，避免长期流任务被海量历史记录淹没。
     */
    public ObjectNode deploymentOverview() {
        List<Deployment> deployments = deploymentDao.findAllByDesiredState(Deployment.DESIRED_RUNNING);
        return deploymentOverview(deployments, deployments.size());
    }

    /**
     * 管控列表使用服务端分页，避免任务规模增大后一次加载全部 Deployment 和活动 Job。
     */
    public ObjectNode controlSearch(Map<String, Object> param) {
        int page = ValidateUtil.filterInteger(param.get("page"), true, 1, null, 1);
        int pageSize = ValidateUtil.filterInteger(param.get("pageSize"), true, 1, 500, 15);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        String engine = DPUtil.trim(DPUtil.parseString(param.get("engine")));
        Integer clusterId = DPUtil.empty(param.get("clusterId"))
                ? null : DPUtil.parseInt(param.get("clusterId"));
        Page<Deployment> data = deploymentDao.findAll((root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("desiredState"), Deployment.DESIRED_RUNNING));
            if (!DPUtil.empty(name)) {
                predicates.add(cb.like(root.get("name"), "%" + name + "%"));
            }
            if (!DPUtil.empty(engine)) {
                predicates.add(cb.equal(root.get("engine"), engine));
            }
            if (null != clusterId && clusterId > 0) {
                predicates.add(cb.equal(root.get("clusterId"), clusterId));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }, PageRequest.of(page - 1, pageSize, Sort.by(
                Sort.Order.desc("updatedTime"), Sort.Order.desc("id"))));
        ObjectNode result = deploymentOverview(data.getContent(), data.getTotalElements());
        result.put("page", page);
        result.put("pageSize", pageSize);
        result.put("total", data.getTotalElements());
        return result;
    }

    private ObjectNode deploymentOverview(List<Deployment> deployments, long total) {
        Set<Integer> jobIds = new HashSet<>();
        Set<Integer> clusterIds = new HashSet<>();
        for (Deployment deployment : deployments) {
            if (null != deployment.getActiveJobId() && deployment.getActiveJobId() > 0) {
                jobIds.add(deployment.getActiveJobId());
            }
            if (null != deployment.getClusterId() && deployment.getClusterId() > 0) {
                clusterIds.add(deployment.getClusterId());
            }
        }
        Map<Integer, Job> jobs = new HashMap<>();
        for (Job job : jobDao.findAllById(jobIds)) jobs.put(job.getId(), job);
        Map<Integer, String> clusters = new HashMap<>();
        for (Cluster cluster : clusterDao.findAllById(clusterIds)) {
            clusters.put(cluster.getId(), cluster.getName());
        }

        ObjectNode result = DPUtil.objectNode();
        ArrayNode rows = result.putArray("rows");
        ObjectNode summary = result.putObject("summary");
        int healthy = 0;
        int stale = 0;
        int failed = 0;
        int lost = 0;
        int paused = 0;
        int recovering = 0;
        int stopped = 0;
        int finished = 0;
        int exited = 0;
        int unknown = 0;
        for (Deployment deployment : deployments) {
            Job active = jobs.get(deployment.getActiveJobId());
            String alarmStage = jobAlarmStage(active);
            String health = deploymentHealth(deployment, active, alarmStage);
            switch (health) {
                case "HEALTHY":
                case "STARTING":
                    healthy++;
                    break;
                case "STALE":
                    stale++;
                    break;
                case "FAILED":
                    failed++;
                    break;
                case "LOST":
                    lost++;
                    break;
                case "PAUSED":
                    paused++;
                    break;
                case "RECOVERING":
                    recovering++;
                    break;
                case "STOPPED":
                    stopped++;
                    break;
                case "FINISHED":
                    finished++;
                    break;
                case "EXITED":
                    exited++;
                    break;
                default:
                    unknown++;
                    break;
            }
            ObjectNode row = (ObjectNode) DPUtil.toJSON(deployment);
            row.put("health", health);
            row.put("healthText", healthText(health));
            int targetClusterId = null == deployment.getClusterId() ? 0 : deployment.getClusterId();
            row.put("clusterName", clusters.getOrDefault(
                    targetClusterId, targetClusterId > 0
                            ? "集群 #" + targetClusterId : "本地执行"));
            if (null != active) {
                row.put("activeState", active.getState());
                row.put("activeStateText", states().getOrDefault(active.getState(), active.getState()));
                row.put("remoteJobId", active.getJobId());
                row.put("attemptNo", active.getAttemptNo());
                row.put("startTime", active.getStartTime());
                row.put("updatedTime", active.getUpdatedTime());
                row.put("lastError", DPUtil.empty(active.getAlarm())
                        ? deployment.getLastError() : active.getAlarm());
                row.put("attemptCheckpointPath", active.getCheckpointPath());
                row.put("attemptCheckpointTime", active.getCheckpointTime());
                row.put("parentJobId", active.getParentJobId());
                row.put("retry", active.getRetry());
            }
            rows.add(row);
        }
        summary.put("total", total);
        summary.put("healthy", healthy);
        summary.put("stale", stale);
        summary.put("failed", failed);
        summary.put("lost", lost);
        summary.put("paused", paused);
        summary.put("recovering", recovering);
        summary.put("stopped", stopped);
        summary.put("finished", finished);
        summary.put("exited", exited);
        summary.put("unknown", unknown);
        summary.put("attention", stale + failed + lost + paused + exited + unknown);
        return result;
    }

    private String deploymentHealth(Deployment deployment, Job active, String alarmStage) {
        if (null == active) {
            return Deployment.DESIRED_STOPPED.equals(deployment.getDesiredState())
                    ? "STOPPED" : "LOST";
        }
        if (Deployment.DESIRED_STOPPED.equals(deployment.getDesiredState())) {
            return isActive(active.getState()) ? "STOPPED" : jobHealth(
                    active.getState(), alarmStage, active.getSyncedTime());
        }
        if (Job.STATE_FINISHED.equals(active.getState())
                || Job.STATE_CANCELLED.equals(active.getState())) return "EXITED";
        return jobHealth(active.getState(), alarmStage, active.getSyncedTime());
    }

    private String jobAlarmStage(Job job) {
        if (null == job || DPUtil.empty(job.getAlarm())) return "";
        JsonNode alarm = DPUtil.parseJSON(job.getAlarm());
        return null != alarm && alarm.isObject() ? alarm.path("stage").asText("") : "";
    }

    /**
     * 创建提交中的作业记录
     */
    public Job create(Diagram diagram, Cluster cluster, String triggerType, JsonNode data, JsonNode frame, int uid) {
        return create(diagram, cluster, triggerType, data, frame, uid, null, null, null);
    }

    /**
     * 创建部署运行实例。deploymentId/attemptNo/parentJobId 用于把恢复链归入同一
     * 逻辑任务；requestId 在提交前落库，确保超时后仍可识别远程是否已创建实例。
     */
    public Job create(Diagram diagram, Cluster cluster, String triggerType, JsonNode data, JsonNode frame,
                      int uid, Integer deploymentId, Integer attemptNo, Integer parentJobId) {
        if (null == diagram || null == diagram.getId() || diagram.getId() < 1) {
            throw new IllegalArgumentException("作业必须关联有效的编排流程");
        }
        long time = System.currentTimeMillis();
        Job job = Job.builder()
                .diagramId(diagram.getId())
                .clusterId(null == cluster ? 0 : cluster.getId())
                .deploymentId(referenceId(deploymentId))
                .attemptNo(referenceId(attemptNo))
                .parentJobId(referenceId(parentJobId))
                .requestId(UUID.randomUUID().toString().replace("-", ""))
                .name(null == diagram ? "未命名作业" : diagram.getName())
                .engine(null == diagram ? "" : diagram.getEngine())
                .model(null == diagram ? "" : diagram.getModel())
                .triggerType(triggerType)
                .jobId("")
                .state(Job.STATE_SUBMITTING)
                .retry(0)
                .autoRecover(null != diagram && ("stream".equals(diagram.getModel())
                        || (null != diagram.getAutoRecover() && 1 == diagram.getAutoRecover())) ? 1 : 0)
                .notified(0)
                .alarm("")
                .data(DPUtil.stringify(data))
                .content(DPUtil.stringify(frame))
                .outputs("")
                .result("")
                .checkpointPath(checkpointPath(frame))
                .checkpointTime(0L)
                .startTime(time)
                .endTime(0L)
                .syncedTime(time)
                .createdUid(uid)
                .createdTime(time)
                .updatedUid(uid)
                .updatedTime(time)
                .build();
        return jobDao.save(job);
    }

    private Integer referenceId(Integer id) {
        return null == id || id < 1 ? 0 : id;
    }

    private String checkpointPath(JsonNode frame) {
        if (null == frame) return "";
        return DPUtil.trim(frame.at("/checkpoint/path").asText(""));
    }

    /**
     * 提交完成，回填远程作业标识与运行状态
     */
    public Job submitted(Job job, String jobId, String state, JsonNode result) {
        job.setJobId(jobId);
        job.setState(DPUtil.empty(state) ? Job.STATE_RUNNING : state);
        job.setResult(DPUtil.stringify(result));
        job.setSyncedTime(System.currentTimeMillis());
        job.setUpdatedTime(job.getSyncedTime());
        return jobDao.save(job);
    }

    /**
     * 节点调试结果回填
     */
    public Job debugged(Job job, JsonNode outputs) {
        // 调试请求是同步执行的，返回输出即代表本次调试结束，不能沿用创建时的“提交中”状态。
        job.setState(Job.STATE_FINISHED);
        job.setAlarm("");
        job.setOutputs(DPUtil.stringify(outputs));
        job.setEndTime(System.currentTimeMillis());
        job.setSyncedTime(job.getEndTime());
        job.setUpdatedTime(job.getEndTime());
        return jobDao.save(job);
    }

    public Job failed(Job job, String message) {
        long time = System.currentTimeMillis();
        job.setState(Job.STATE_FAILED);
        job.setAlarm(message);
        job.setEndTime(time);
        job.setSyncedTime(time);
        job.setUpdatedTime(time);
        return jobDao.save(job);
    }

    public Job unknown(Job job, String message, JsonNode result) {
        long time = System.currentTimeMillis();
        job.setState(Job.STATE_UNKNOWN);
        job.setAlarm(message);
        job.setResult(DPUtil.stringify(result));
        job.setSyncedTime(time);
        job.setUpdatedTime(time);
        return jobDao.save(job);
    }

    public Job state(Job job, String state, String alarm, String result) {
        long time = System.currentTimeMillis();
        job.setState(state);
        if (!DPUtil.empty(alarm)) job.setAlarm(alarm);
        if (!DPUtil.empty(result)) job.setResult(result);
        if (isTerminal(state)) job.setEndTime(time);
        job.setSyncedTime(time);
        job.setUpdatedTime(time);
        return jobDao.save(job);
    }

    public boolean isTerminal(String state) {
        return Job.STATE_FINISHED.equals(state) || Job.STATE_FAILED.equals(state)
                || Job.STATE_CANCELLED.equals(state) || Job.STATE_LOST.equals(state);
    }

    public boolean isActive(String state) {
        return Job.STATE_SUBMITTING.equals(state) || Job.STATE_RUNNING.equals(state)
                || Job.STATE_PAUSED.equals(state) || Job.STATE_RECOVERING.equals(state);
    }

    /**
     * 将远程集群返回的状态映射为本地状态
     */
    public String mapState(String remote) {
        if (DPUtil.empty(remote)) return Job.STATE_UNKNOWN;
        switch (remote.toUpperCase()) {
            case "RUNNING":
            case "CREATED":
            case "INITIALIZING":
            case "RECONCILING":
            case "SUBMITTED":
                return Job.STATE_RUNNING;
            case "RESTARTING":
                return Job.STATE_RECOVERING;
            case "FINISHED":
            case "SUCCEEDED":
            case "SUCCESS":
            case "COMPLETED":
                return Job.STATE_FINISHED;
            case "FAILED":
            case "ERROR":
            case "FAIL":
            case "DEAD":
                return Job.STATE_FAILED;
            case "LOST":
            case "NOT_FOUND":
                return Job.STATE_LOST;
            case "SUSPENDED":
                return Job.STATE_PAUSED;
            case "CANCELED":
            case "CANCELLED":
            case "CANCELLING":
            case "KILLED":
                return Job.STATE_CANCELLED;
            default:
                return Job.STATE_UNKNOWN;
        }
    }

    public List<Job> running() {
        return jobDao.findAllByStateIn(Arrays.asList(
                Job.STATE_SUBMITTING, Job.STATE_RUNNING,
                Job.STATE_PAUSED, Job.STATE_RECOVERING));
    }

    public List<Job> runningNonStream() {
        return jobDao.findAllByStateInAndModelNot(Arrays.asList(
                Job.STATE_SUBMITTING, Job.STATE_RUNNING,
                Job.STATE_PAUSED, Job.STATE_RECOVERING), "stream");
    }

    public Job save(Job job) {
        job.setUpdatedTime(System.currentTimeMillis());
        return jobDao.save(job);
    }

    public String deploymentState(Job job) {
        if (null == job || null == job.getDeploymentId() || job.getDeploymentId() < 1) return "";
        return deploymentDao.findById(job.getDeploymentId())
                .map(Deployment::getDesiredState).orElse("");
    }

    public int countRunning(Integer diagramId) {
        int count = 0;
        for (String state : Arrays.asList(
                Job.STATE_SUBMITTING, Job.STATE_RUNNING,
                Job.STATE_PAUSED, Job.STATE_RECOVERING)) {
            count += jobDao.countByDiagramIdAndState(diagramId, state);
        }
        return count;
    }

    @Transactional
    public Map<String, Object> delete(List<Integer> ids, HttpServletRequest request) {
        if (!rbacService.hasPermit(request, "delete") && !rbacService.hasPermit(request, "")) {
            return ApiUtil.result(9403, null, null);
        }
        if (null == ids || ids.isEmpty()) return ApiUtil.result(1001, "请选择待删除的作业", ids);
        Set<Integer> requested = new LinkedHashSet<>();
        for (Integer id : ids) {
            if (null != id && id > 0) requested.add(id);
        }
        List<Job> jobs = jobDao.findAllById(requested);
        Map<Integer, String> reasons = deletionProtection(requested, jobs);
        Set<Integer> existing = new HashSet<>();
        for (Job job : jobs) existing.add(job.getId());
        for (Integer id : requested) {
            if (!existing.contains(id)) reasons.put(id, "记录不存在或已被清理");
        }
        List<Integer> deletedIds = new ArrayList<>();
        for (Integer id : requested) {
            if (!reasons.containsKey(id)) deletedIds.add(id);
        }
        if (!deletedIds.isEmpty()) jobDao.deleteAllByIdInBatch(deletedIds);

        ObjectNode data = DPUtil.objectNode();
        data.put("requested", requested.size());
        data.put("deleted", deletedIds.size());
        data.put("skipped", reasons.size());
        data.put("deletedIds", DPUtil.toJSON(deletedIds));
        ArrayNode skippedItems = data.putArray("skippedItems");
        for (Map.Entry<Integer, String> entry : reasons.entrySet()) {
            skippedItems.addObject()
                    .put("id", entry.getKey())
                    .put("reason", entry.getValue());
        }
        return ApiUtil.result(0, null, data);
    }

}
