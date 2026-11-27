package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.dao.DeploymentDao;
import com.iisquare.fs.web.bi.dao.JobDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * 流式计算部署的唯一入口。
 *
 * 同一编排和目标集群共享一个 Deployment，人工运行、自动恢复和历史恢复都创建新的
 * Job Attempt，并更新 Deployment 的活动实例，避免长期任务在运行历史中失去归属。
 */
@Service
public class DeploymentService {

    @Autowired
    DeploymentDao deploymentDao;
    @Autowired
    JobDao jobDao;

    public Deployment find(Integer diagramId, Integer clusterId) {
        if (null == diagramId || diagramId < 1) return null;
        int targetCluster = null == clusterId ? 0 : clusterId;
        Optional<Deployment> result = deploymentDao.findFirstByDiagramIdAndClusterId(
                diagramId, targetCluster);
        return result.orElse(null);
    }

    /**
     * 创建或刷新部署定义。该方法只维护期望状态和运行配置，不改写已有运行记录。
     */
    public Deployment prepare(Diagram diagram, Cluster cluster, int uid) {
        if (null == diagram || diagram.getId() == null
                || !"stream".equals(diagram.getModel())) return null;
        int clusterId = null == cluster ? 0 : cluster.getId();
        Deployment deployment = find(diagram.getId(), clusterId);
        long now = System.currentTimeMillis();
        if (null == deployment) {
            deployment = Deployment.builder()
                    .diagramId(diagram.getId())
                    .clusterId(clusterId)
                    .desiredState(Deployment.DESIRED_RUNNING)
                    .checkpointPath(DPUtil.trim(diagram.getCheckpointPath()))
                    .checkpointInterval(normalizeInterval(diagram.getCheckpointInterval()))
                    .lastError("")
                    .createdUid(uid)
                    .createdTime(now)
                    .build();
        } else {
            deployment.setDesiredState(Deployment.DESIRED_RUNNING);
            deployment.setCheckpointPath(DPUtil.trim(diagram.getCheckpointPath()));
            deployment.setCheckpointInterval(normalizeInterval(diagram.getCheckpointInterval()));
        }
        deployment.setName(DPUtil.parseString(diagram.getName()));
        deployment.setEngine(DPUtil.parseString(diagram.getEngine()));
        deployment.setModel(DPUtil.parseString(diagram.getModel()));
        deployment.setUpdatedUid(uid);
        deployment.setUpdatedTime(now);
        return deploymentDao.save(deployment);
    }

    /**
     * 绑定新的运行实例。Attempt 序号在当前部署内递增，供远程作业名称和服务端幂等查询使用。
     */
    public Job bind(Deployment deployment, Job job) {
        if (null == deployment || null == job) return job;
        long now = System.currentTimeMillis();
        job.setDeploymentId(deployment.getId());
        if (null == job.getAttemptNo() || job.getAttemptNo() < 1) {
            job.setAttemptNo(nextAttempt(deployment.getId()));
        }
        deployment.setActiveJobId(job.getId());
        deployment.setLastJobId(job.getId());
        deployment.setLastSyncTime(now);
        deployment.setLastError("");
        deployment.setUpdatedTime(now);
        deploymentDao.save(deployment);
        return jobDao.save(job);
    }

    public int nextAttempt(Integer deploymentId) {
        if (null == deploymentId || deploymentId < 1) return 1;
        long count = jobDao.countByDeploymentId(deploymentId);
        return (int) Math.min(Integer.MAX_VALUE, count + 1L);
    }

    public void touch(Job job, String error) {
        Deployment deployment = deployment(job);
        if (null == deployment) return;
        deployment.setLastSyncTime(System.currentTimeMillis());
        deployment.setLastError(DPUtil.trim(error));
        if (null != job && null != job.getId()) {
            deployment.setLastJobId(job.getId());
        }
        deployment.setUpdatedTime(System.currentTimeMillis());
        deploymentDao.save(deployment);
    }

    public void stop(Job job) {
        Deployment deployment = deployment(job);
        if (null == deployment) return;
        deployment.setDesiredState(Deployment.DESIRED_STOPPED);
        deployment.setUpdatedTime(System.currentTimeMillis());
        deploymentDao.save(deployment);
    }

    public Deployment deployment(Job job) {
        if (null == job || null == job.getDeploymentId() || job.getDeploymentId() < 1) return null;
        return deploymentDao.findById(job.getDeploymentId()).orElse(null);
    }

    public List<Deployment> managed() {
        return deploymentDao.findAllByDesiredState(Deployment.DESIRED_RUNNING);
    }

    /**
     * 流式运行只有归属于期望运行中的部署时才纳入监控。手动取消会把部署移出管控，
     * 后续不再查询也不自动恢复；批处理和历史调试继续沿用原有状态跟踪。
     */
    public boolean managed(Job job) {
        if (null == job) return false;
        if (!"stream".equals(job.getModel())) return true;
        Deployment deployment = deployment(job);
        return null != deployment
                && Deployment.DESIRED_RUNNING.equals(deployment.getDesiredState());
    }

    public boolean desiredRunning(Job job) {
        Deployment deployment = deployment(job);
        return null != deployment
                && Deployment.DESIRED_RUNNING.equals(deployment.getDesiredState());
    }

    public static int normalizeInterval(Integer interval) {
        return null == interval ? 0 : Math.max(0, interval);
    }

    /**
     * 历史快照中的检查点运行配置仍是本次恢复的事实来源。
     */
    public void bindCheckpoint(Job job, JsonNode frame) {
        if (null == job) return;
        JsonNode checkpoint = null == frame ? null : frame.at("/checkpoint");
        if (null == checkpoint || !checkpoint.isObject()) return;
        String path = DPUtil.trim(checkpoint.path("path").asText(""));
        if (!DPUtil.empty(path)) job.setCheckpointPath(path);
    }

}
