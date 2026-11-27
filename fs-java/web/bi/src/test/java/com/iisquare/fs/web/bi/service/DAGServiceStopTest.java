package com.iisquare.fs.web.bi.service;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.core.rpc.FlinkRpc;
import org.junit.Assert;
import org.junit.Test;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class DAGServiceStopTest {

    @Test
    public void removesFailedManagedJobWithoutRemoteCancel() {
        JobService jobs = mock(JobService.class);
        DeploymentService deployments = mock(DeploymentService.class);
        DAGService service = new DAGService();
        service.jobService = jobs;
        service.deploymentService = deployments;
        Job failed = Job.builder()
                .id(10).deploymentId(7).model("stream").state(Job.STATE_FAILED).build();
        Deployment deployment = Deployment.builder()
                .id(7).desiredState(Deployment.DESIRED_RUNNING).build();
        when(jobs.info(10)).thenReturn(failed);
        when(jobs.isActive(Job.STATE_FAILED)).thenReturn(false);
        when(deployments.deployment(failed)).thenReturn(deployment);

        Map<String, Object> result = service.stop(10);

        Assert.assertTrue(ApiUtil.succeed(result));
        verify(deployments).stop(failed);
        Assert.assertFalse((Boolean) ((Map<?, ?>) result.get("data")).get("managed"));
    }

    @Test
    public void manualCancelLeavesControlBeforeRemoteCancel() {
        JobService jobs = mock(JobService.class);
        DeploymentService deployments = mock(DeploymentService.class);
        ClusterService clusters = mock(ClusterService.class);
        FlinkRpc flink = mock(FlinkRpc.class);
        DAGService service = new DAGService();
        service.jobService = jobs;
        service.deploymentService = deployments;
        service.clusterService = clusters;
        service.flinkRpc = flink;
        Job running = Job.builder()
                .id(10).deploymentId(7).clusterId(3).engine("flink")
                .model("stream").state(Job.STATE_RUNNING).jobId("remote-10").build();
        when(jobs.info(10)).thenReturn(running);
        when(jobs.isTerminal(Job.STATE_RUNNING)).thenReturn(false);
        when(clusters.info(3)).thenReturn(Cluster.builder().id(3).content("{}").build());

        service.cancel(10);

        verify(deployments).stop(running);
    }

    @Test
    public void cancelWithoutRemoteIdStopsManagementAndMarksCancelled() {
        JobService jobs = mock(JobService.class);
        DeploymentService deployments = mock(DeploymentService.class);
        DAGService service = new DAGService();
        service.jobService = jobs;
        service.deploymentService = deployments;
        Job submitting = Job.builder()
                .id(10).deploymentId(7).engine("flink").model("stream")
                .state(Job.STATE_SUBMITTING).jobId("").build();
        when(jobs.info(10)).thenReturn(submitting);
        when(jobs.isTerminal(Job.STATE_SUBMITTING)).thenReturn(false);

        Map<String, Object> result = service.cancel(10);

        Assert.assertTrue(ApiUtil.succeed(result));
        verify(deployments).stop(submitting);
        verify(jobs).state(submitting, Job.STATE_CANCELLED,
                "作业尚未获取远程标识，已取消本地运行并移出管控列表", null);
    }

}
