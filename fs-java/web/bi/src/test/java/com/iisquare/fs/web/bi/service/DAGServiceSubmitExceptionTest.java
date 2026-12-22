package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import com.iisquare.fs.web.core.rpc.FlinkRpc;
import com.iisquare.fs.web.core.rpc.SparkRpc;
import feign.Request;
import feign.Response;
import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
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
    public void marksBackgroundLocalBatchAsRunning() {
        JobService jobs = mock(JobService.class);
        SparkRpc spark = mock(SparkRpc.class);
        DAGService service = new DAGService();
        service.jobService = jobs;
        service.sparkRpc = spark;
        Job job = Job.builder().id(11).name("本地批任务").engine("spark").model("batch").build();
        Diagram diagram = Diagram.builder().id(2).engine("spark").model("batch").build();
        ObjectNode frame = DPUtil.objectNode();
        frame.putObject("cluster").put("mode", "local");
        ObjectNode data = DPUtil.objectNode();
        data.put("submissionId", "local-batch-1");
        data.put("driverState", "RUNNING");
        data.put("asynchronous", true);
        when(spark.post(eq("/bi/dag"), any(JsonNode.class)))
                .thenReturn(response(ApiUtil.result(0, null, data)));
        when(jobs.submitted(eq(job), eq("local-batch-1"), eq(Job.STATE_RUNNING), any(JsonNode.class)))
                .thenReturn(job);

        Map<String, Object> result = service.submit(
                job, diagram, frame, Job.TRIGGER_MANUAL);

        Assert.assertEquals(0, ApiUtil.code(result));
        Assert.assertEquals(Job.STATE_RUNNING, result.get("state"));
        verify(jobs).submitted(eq(job), eq("local-batch-1"), eq(Job.STATE_RUNNING), any(JsonNode.class));
    }

    @Test
    public void keepsLegacySynchronousLocalBatchFinished() {
        JobService jobs = mock(JobService.class);
        SparkRpc spark = mock(SparkRpc.class);
        DAGService service = new DAGService();
        service.jobService = jobs;
        service.sparkRpc = spark;
        Job job = Job.builder().id(12).name("旧版本地批任务").engine("spark").model("batch").build();
        Diagram diagram = Diagram.builder().id(2).engine("spark").model("batch").build();
        ObjectNode frame = DPUtil.objectNode();
        frame.putObject("cluster").put("mode", "local");
        when(spark.post(eq("/bi/dag"), any(JsonNode.class)))
                .thenReturn(response(ApiUtil.result(0, null, DPUtil.objectNode())));
        when(jobs.submitted(eq(job), eq(""), eq(Job.STATE_FINISHED), any(JsonNode.class)))
                .thenReturn(job);

        Map<String, Object> result = service.submit(
                job, diagram, frame, Job.TRIGGER_MANUAL);

        Assert.assertEquals(0, ApiUtil.code(result));
        Assert.assertEquals(Job.STATE_FINISHED, result.get("state"));
        verify(jobs).submitted(eq(job), eq(""), eq(Job.STATE_FINISHED), any(JsonNode.class));
    }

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

    private Response response(Map<String, Object> result) {
        Request request = Request.create(
                Request.HttpMethod.POST,
                "http://127.0.0.1/bi/dag",
                Map.of(),
                null,
                StandardCharsets.UTF_8
        );
        return Response.builder()
                .status(200)
                .headers(Map.of())
                .request(request)
                .body(DPUtil.stringify(result), StandardCharsets.UTF_8)
                .build();
    }

}
