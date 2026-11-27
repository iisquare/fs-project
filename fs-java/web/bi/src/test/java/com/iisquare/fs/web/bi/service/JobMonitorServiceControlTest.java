package com.iisquare.fs.web.bi.service;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.dao.DiagramDao;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import org.junit.Test;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JobMonitorServiceControlTest {

    @Test
    public void managedStreamRecoversEvenWhenLegacyAutoRecoverFlagIsOff() {
        DiagramDao diagrams = mock(DiagramDao.class);
        DeploymentService deployments = mock(DeploymentService.class);
        JobService jobs = mock(JobService.class);
        DAGService dag = mock(DAGService.class);
        JobMonitorService monitor = new JobMonitorService();
        monitor.diagramDao = diagrams;
        monitor.deploymentService = deployments;
        monitor.jobService = jobs;
        monitor.dagService = dag;
        Job failed = Job.builder()
                .id(10).diagramId(2).deploymentId(7).clusterId(3)
                .name("订单流").model("stream").state(Job.STATE_FAILED)
                .retry(0).autoRecover(0).build();
        Job recovered = Job.builder().id(11).deploymentId(7).build();
        Diagram diagram = Diagram.builder().id(2).status(1).autoRecover(0).maxRetry(3).build();
        Map<String, Object> restoreResult = ApiUtil.result(0, null, true);
        restoreResult.put("job", 11);
        when(deployments.desiredRunning(failed)).thenReturn(true);
        when(diagrams.findById(2)).thenReturn(Optional.of(diagram));
        when(dag.restore(eq(10), any(), isNull(), eq(Job.TRIGGER_RECOVER)))
                .thenReturn(restoreResult);
        when(jobs.info(11)).thenReturn(recovered);

        monitor.autoRecover(failed);

        verify(dag).restore(eq(10), any(), isNull(), eq(Job.TRIGGER_RECOVER));
        verify(jobs).save(recovered);
    }

    @Test
    public void unmanagedDeploymentDoesNotRestore() {
        DeploymentService deployments = mock(DeploymentService.class);
        DAGService dag = mock(DAGService.class);
        JobMonitorService monitor = new JobMonitorService();
        monitor.deploymentService = deployments;
        monitor.dagService = dag;
        Job failed = Job.builder().id(10).deploymentId(7)
                .model("stream").state(Job.STATE_FAILED).build();
        when(deployments.desiredRunning(failed)).thenReturn(false);

        monitor.autoRecover(failed);

        verify(dag, never()).restore(any(), any(), any(), any());
    }

    @Test
    public void zeroMaxRetryMarksManualInterventionWithoutRestoring() {
        DiagramDao diagrams = mock(DiagramDao.class);
        DeploymentService deployments = mock(DeploymentService.class);
        JobService jobs = mock(JobService.class);
        DAGService dag = mock(DAGService.class);
        AlarmService alarms = mock(AlarmService.class);
        JobMonitorService monitor = new JobMonitorService();
        monitor.diagramDao = diagrams;
        monitor.deploymentService = deployments;
        monitor.jobService = jobs;
        monitor.dagService = dag;
        monitor.alarmService = alarms;
        Job failed = Job.builder()
                .id(10).diagramId(2).deploymentId(7).clusterId(3)
                .name("订单流").model("stream").state(Job.STATE_FAILED)
                .retry(0).autoRecover(1).build();
        Diagram diagram = Diagram.builder().id(2).status(1).maxRetry(0).build();
        when(deployments.desiredRunning(failed)).thenReturn(true);
        when(diagrams.findById(2)).thenReturn(Optional.of(diagram));
        when(alarms.alarm(eq(failed), eq("JOB_RECOVER_EXHAUSTED"), any()))
                .thenReturn(DPUtil.objectNode());

        monitor.autoRecover(failed);

        verify(dag, never()).restore(any(), any(), any(), any());
        verify(jobs).save(failed);
    }

}
