package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.dao.DiagramDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Deployment;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.core.rpc.SparkRpc;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class DAGServiceRestoreTest {

    @Test
    public void restoresHistoricalFrameAndCheckpointInsteadOfCurrentDiagram() {
        JobService jobs = mock(JobService.class);
        ClusterService clusters = mock(ClusterService.class);
        DiagramDao diagrams = mock(DiagramDao.class);
        DeploymentService deployments = mock(DeploymentService.class);
        SparkRpc rpc = mock(SparkRpc.class);
        DAGService service = new DAGService();
        service.jobService = jobs;
        service.clusterService = clusters;
        service.diagramDao = diagrams;
        service.deploymentService = deployments;
        service.sparkRpc = rpc;
        service.alarmService = mock(AlarmService.class);

        ObjectNode snapshot = DPUtil.objectNode();
        snapshot.put("id", 2).put("name", "历史订单流").put("engine", "spark")
                .put("model", "stream").put("resourceAmount", 3);
        snapshot.putArray("nodes").addObject().put("id", "source-1").put("name", "历史节点");
        snapshot.putArray("edges");
        snapshot.putObject("checkpoint").put("path", "s3://state/orders").put("interval", 30000);
        snapshot.putObject("data").put("bizDate", "2026-11-24");
        Job source = Job.builder()
                .id(50).diagramId(2).clusterId(3).name("历史订单流")
                .engine("spark").model("stream").state(Job.STATE_FAILED)
                .content(DPUtil.stringify(snapshot))
                .data("{\"bizDate\":\"2026-11-24\"}")
                .checkpointPath("s3://state/orders/chk-12")
                .build();
        Cluster cluster = Cluster.builder().id(3).name("spark-prod").content("{}").build();
        Deployment deployment = Deployment.builder()
                .id(9).diagramId(2).clusterId(3).name("历史订单流")
                .engine("spark").model("stream")
                .desiredState(Deployment.DESIRED_RUNNING)
                .build();
        Job restored = Job.builder().id(100).name("历史订单流")
                .attemptNo(2).requestId("request-100").build();
        when(jobs.info(50)).thenReturn(source);
        when(clusters.info(3)).thenReturn(cluster);
        when(diagrams.findById(2)).thenReturn(Optional.empty());
        when(deployments.find(2, 3)).thenReturn(deployment);
        when(deployments.prepare(any(Diagram.class), eq(cluster), eq(0))).thenReturn(deployment);
        when(deployments.nextAttempt(9)).thenReturn(2);
        when(jobs.create(any(Diagram.class), eq(cluster), eq(Job.TRIGGER_RECOVER),
                any(), any(), eq(0), eq(9), eq(2), eq(50))).thenReturn(restored);

        Map<String, Object> result = service.restore(
                50, Map.of("clusterId", 3), null, Job.TRIGGER_RECOVER);

        Assert.assertEquals(100, result.get("job"));
        ArgumentCaptor<ObjectNode> frame = ArgumentCaptor.forClass(ObjectNode.class);
        verify(jobs).create(any(Diagram.class), eq(cluster), eq(Job.TRIGGER_RECOVER),
                any(), frame.capture(), eq(0), eq(9), eq(2), eq(50));
        Assert.assertEquals("历史节点", frame.getValue().at("/nodes/0/name").asText());
        Assert.assertEquals("2026-11-24", frame.getValue().at("/data/bizDate").asText());
        Assert.assertEquals("s3://state/orders/chk-12",
                frame.getValue().at("/recovery/savepointPath").asText());
        Assert.assertFalse(frame.getValue().has("diagramUrl"));
    }

}
