package com.iisquare.fs.web.bi.service;

import com.iisquare.fs.web.bi.dao.DeploymentDao;
import com.iisquare.fs.web.bi.dao.JobDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import org.junit.Assert;
import org.junit.Test;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class DeploymentServiceTest {

    @Test
    public void reusesStableDeploymentForDiagramAndCluster() {
        DeploymentDao deploymentDao = mock(DeploymentDao.class);
        JobDao jobDao = mock(JobDao.class);
        DeploymentService service = new DeploymentService();
        service.deploymentDao = deploymentDao;
        service.jobDao = jobDao;
        Diagram diagram = Diagram.builder()
                .id(7).name("订单流").engine("flink").model("stream")
                .checkpointPath("hdfs:///fs-bi/orders").checkpointInterval(30000)
                .build();
        Cluster cluster = Cluster.builder().id(3).name("prod").build();
        Deployment existing = Deployment.builder()
                .id(11).diagramId(7).clusterId(3).desiredState(Deployment.DESIRED_STOPPED)
                .build();
        when(deploymentDao.findFirstByDiagramIdAndClusterId(7, 3))
                .thenReturn(Optional.of(existing));
        when(deploymentDao.save(any(Deployment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Deployment deployment = service.prepare(diagram, cluster, 9);

        Assert.assertEquals(Integer.valueOf(11), deployment.getId());
        Assert.assertEquals(Deployment.DESIRED_RUNNING, deployment.getDesiredState());
        Assert.assertEquals("hdfs:///fs-bi/orders", deployment.getCheckpointPath());
        Assert.assertEquals(Integer.valueOf(30000), deployment.getCheckpointInterval());
    }

    @Test
    public void bindKeepsPersistedAttemptNumber() {
        DeploymentDao deploymentDao = mock(DeploymentDao.class);
        JobDao jobDao = mock(JobDao.class);
        DeploymentService service = new DeploymentService();
        service.deploymentDao = deploymentDao;
        service.jobDao = jobDao;
        Deployment deployment = Deployment.builder().id(2).build();
        Job job = Job.builder().id(20).deploymentId(2).attemptNo(4).build();
        when(deploymentDao.save(any(Deployment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.bind(deployment, job);

        Assert.assertEquals(Integer.valueOf(4), job.getAttemptNo());
        Assert.assertEquals(Integer.valueOf(20), deployment.getActiveJobId());
    }

    @Test
    public void onlyStreamWithRunningDesiredStateIsManaged() {
        DeploymentDao deploymentDao = mock(DeploymentDao.class);
        DeploymentService service = new DeploymentService();
        service.deploymentDao = deploymentDao;
        Job stream = Job.builder().id(20).deploymentId(2).model("stream").build();
        Job batch = Job.builder().id(21).model("batch").build();
        Deployment stopped = Deployment.builder()
                .id(2).desiredState(Deployment.DESIRED_STOPPED).build();
        when(deploymentDao.findById(2)).thenReturn(Optional.of(stopped));

        Assert.assertFalse(service.managed(stream));
        Assert.assertTrue(service.managed(batch));

        stopped.setDesiredState(Deployment.DESIRED_RUNNING);
        Assert.assertTrue(service.managed(stream));
    }

}
