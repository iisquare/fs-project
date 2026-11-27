package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.web.bi.dao.ClusterDao;
import com.iisquare.fs.web.bi.dao.DeploymentDao;
import com.iisquare.fs.web.bi.dao.JobDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Job;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JobServiceDeploymentOverviewTest {

    @Test
    public void summarizesDeploymentHealthFromActiveAttempt() {
        DeploymentDao deploymentDao = mock(DeploymentDao.class);
        JobDao jobDao = mock(JobDao.class);
        ClusterDao clusterDao = mock(ClusterDao.class);
        JobService service = new JobService();
        service.deploymentDao = deploymentDao;
        service.jobDao = jobDao;
        service.clusterDao = clusterDao;
        service.staleTimeout = 180000L;
        long now = System.currentTimeMillis();
        Deployment deployment = Deployment.builder()
                .id(1).diagramId(2).clusterId(3).name("实时订单")
                .engine("flink").model("stream")
                .desiredState(Deployment.DESIRED_RUNNING)
                .activeJobId(10).lastJobId(10)
                .lastSyncTime(now).lastError("")
                .build();
        Job active = Job.builder()
                .id(10).deploymentId(1).attemptNo(2)
                .name("实时订单").engine("flink").model("stream")
                .state(Job.STATE_RUNNING).jobId("remote-10")
                .syncedTime(now).startTime(now)
                .build();
        when(deploymentDao.findAllByDesiredState(Deployment.DESIRED_RUNNING))
                .thenReturn(List.of(deployment));
        when(jobDao.findAllById(any())).thenReturn(List.of(active));
        when(clusterDao.findAllById(any())).thenReturn(List.of(
                Cluster.builder().id(3).name("flink-prod").build()));

        ObjectNode overview = service.deploymentOverview();

        Assert.assertEquals(1, overview.at("/summary/total").asInt());
        Assert.assertEquals(1, overview.at("/summary/healthy").asInt());
        Assert.assertEquals("HEALTHY", overview.at("/rows/0/health").asText());
        Assert.assertEquals("flink-prod", overview.at("/rows/0/clusterName").asText());
        Assert.assertEquals(2, overview.at("/rows/0/attemptNo").asInt());
        verify(deploymentDao).findAllByDesiredState(Deployment.DESIRED_RUNNING);
    }

    @Test
    public void controlListUsesServerPaginationAndManagedDeploymentsOnly() {
        DeploymentDao deploymentDao = mock(DeploymentDao.class);
        JobDao jobDao = mock(JobDao.class);
        ClusterDao clusterDao = mock(ClusterDao.class);
        JobService service = new JobService();
        service.deploymentDao = deploymentDao;
        service.jobDao = jobDao;
        service.clusterDao = clusterDao;
        Deployment deployment = Deployment.builder()
                .id(1).diagramId(2).clusterId(0).name("管控任务")
                .engine("flink").model("stream")
                .desiredState(Deployment.DESIRED_RUNNING)
                .activeJobId(0).lastJobId(0)
                .build();
        when(deploymentDao.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(deployment)));
        when(jobDao.findAllById(any())).thenReturn(List.of());
        when(clusterDao.findAllById(any())).thenReturn(List.of());

        ObjectNode result = service.controlSearch(Map.of("page", 2, "pageSize", 20));

        Assert.assertEquals(2, result.path("page").asInt());
        Assert.assertEquals(20, result.path("pageSize").asInt());
        Assert.assertEquals(1, result.path("total").asInt());
        Assert.assertEquals("LOST", result.at("/rows/0/health").asText());
    }

}
