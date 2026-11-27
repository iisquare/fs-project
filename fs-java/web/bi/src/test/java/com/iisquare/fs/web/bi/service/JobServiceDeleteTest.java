package com.iisquare.fs.web.bi.service;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.dao.DeploymentDao;
import com.iisquare.fs.web.bi.dao.JobDao;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Assert;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JobServiceDeleteTest {

    @Test
    public void protectsManagedLatestAttemptFromHistoryCleanup() {
        JobDao jobs = mock(JobDao.class);
        DeploymentDao deployments = mock(DeploymentDao.class);
        DefaultRbacService rbac = mock(DefaultRbacService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        JobService service = new JobService();
        service.jobDao = jobs;
        service.deploymentDao = deployments;
        service.rbacService = rbac;
        Job failed = Job.builder()
                .id(20).deploymentId(7).model("stream").state(Job.STATE_FAILED).build();
        Deployment deployment = Deployment.builder()
                .id(7).lastJobId(20).activeJobId(0)
                .desiredState(Deployment.DESIRED_RUNNING).build();
        List<Integer> ids = List.of(20);
        when(rbac.hasPermit(request, "delete")).thenReturn(true);
        when(jobs.findAllById(any())).thenReturn(List.of(failed));
        when(deployments.findAllByActiveJobIdInOrLastJobIdIn(any(), any()))
                .thenReturn(List.of(deployment));

        Map<String, Object> result = service.delete(ids, request);

        ObjectNode data = ApiUtil.data(result, ObjectNode.class);
        Assert.assertTrue(ApiUtil.succeed(result));
        Assert.assertEquals(0, data.path("deleted").asInt());
        Assert.assertEquals(1, data.path("skipped").asInt());
        verify(jobs, never()).deleteAllByIdInBatch(any());
    }

    @Test
    public void allowsCleanupAfterDeploymentLeavesControlQueue() {
        JobDao jobs = mock(JobDao.class);
        DeploymentDao deployments = mock(DeploymentDao.class);
        DefaultRbacService rbac = mock(DefaultRbacService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        JobService service = new JobService();
        service.jobDao = jobs;
        service.deploymentDao = deployments;
        service.rbacService = rbac;
        Job failed = Job.builder()
                .id(20).deploymentId(7).model("stream").state(Job.STATE_FAILED).build();
        Deployment deployment = Deployment.builder()
                .id(7).lastJobId(20).activeJobId(20)
                .desiredState(Deployment.DESIRED_STOPPED).build();
        List<Integer> ids = List.of(20);
        when(rbac.hasPermit(request, "delete")).thenReturn(true);
        when(jobs.findAllById(any())).thenReturn(List.of(failed));
        when(deployments.findAllByActiveJobIdInOrLastJobIdIn(any(), any()))
                .thenReturn(List.of(deployment));

        Map<String, Object> result = service.delete(ids, request);

        Assert.assertTrue(ApiUtil.succeed(result));
        verify(jobs).deleteAllByIdInBatch(ids);
    }

    @Test
    public void partiallyDeletesAndSkipsCurrentManagedAttempt() {
        JobDao jobs = mock(JobDao.class);
        DeploymentDao deployments = mock(DeploymentDao.class);
        DefaultRbacService rbac = mock(DefaultRbacService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        JobService service = new JobService();
        service.jobDao = jobs;
        service.deploymentDao = deployments;
        service.rbacService = rbac;
        Job current = Job.builder().id(20).state(Job.STATE_FAILED).build();
        Job older = Job.builder().id(21).state(Job.STATE_FAILED).build();
        Deployment deployment = Deployment.builder()
                .id(7).lastJobId(20).activeJobId(20)
                .desiredState(Deployment.DESIRED_RUNNING).build();
        when(jobs.findAllById(any())).thenReturn(List.of(current, older));
        when(deployments.findAllByActiveJobIdInOrLastJobIdIn(any(), any()))
                .thenReturn(List.of(deployment));
        when(rbac.hasPermit(request, "delete")).thenReturn(true);

        Map<String, Object> result = service.delete(List.of(20, 21), request);

        ObjectNode data = ApiUtil.data(result, ObjectNode.class);
        Assert.assertEquals(2, data.path("requested").asInt());
        Assert.assertEquals(1, data.path("deleted").asInt());
        Assert.assertEquals(1, data.path("skipped").asInt());
        Assert.assertEquals(21, data.at("/deletedIds/0").asInt());
        Assert.assertEquals(20, data.at("/skippedItems/0/id").asInt());
        verify(jobs).deleteAllByIdInBatch(List.of(21));
    }

}
