package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.core.rpc.FlinkRpc;
import org.junit.Assert;
import org.junit.Test;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class DAGServiceSubmitExceptionTest {

    @Test
    public void marksUnknownAndReleasesDeploymentWhenRpcThrows() {
        JobService jobs = mock(JobService.class);
        DeploymentService deployments = mock(DeploymentService.class);
        AlarmService alarms = mock(AlarmService.class);
        FlinkRpc flink = mock(FlinkRpc.class);
        DAGService service = new DAGService();
        service.jobService = jobs;
        service.deploymentService = deployments;
        service.alarmService = alarms;
        service.flinkRpc = flink;
        Job job = Job.builder().id(10).name("流任务").engine("flink").model("stream").build();
        Diagram diagram = Diagram.builder().id(2).engine("flink").model("stream").build();
        ObjectNode frame = DPUtil.objectNode();
        frame.putObject("cluster").put("mode", "remote");
        when(flink.post(eq("/bi/dag"), any(JsonNode.class)))
                .thenThrow(new RuntimeException("Connection refused"));
        when(alarms.alarm(eq(job), eq("SUBMIT_EXCEPTION"), anyString()))
                .thenReturn(DPUtil.objectNode());

        Map<String, Object> result = service.submit(
                job, diagram, frame, Job.TRIGGER_MANUAL);

        Assert.assertEquals(1500, ApiUtil.code(result));
        verify(jobs).unknown(eq(job), eq("提交计算服务异常：Connection refused"), any(JsonNode.class));
        verify(jobs, never()).failed(any(), anyString());
        verify(deployments).touch(job, "提交计算服务异常：Connection refused");
    }

}
