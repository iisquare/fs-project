package com.iisquare.fs.web.bi.service;

import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.dao.JobDao;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.bi.entity.Job;
import org.junit.Assert;
import org.junit.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class JobServiceCreateTest {

    @Test
    public void storesUnsetRelationsAsSchemaSentinels() {
        JobDao jobs = mock(JobDao.class);
        JobService service = new JobService();
        service.jobDao = jobs;
        when(jobs.save(any(Job.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Diagram diagram = Diagram.builder()
                .id(2).name("批处理").engine("spark").model("batch").build();

        Job created = service.create(diagram, null, Job.TRIGGER_MANUAL,
                DPUtil.objectNode(), DPUtil.objectNode(), 1);

        Assert.assertEquals(Integer.valueOf(2), created.getDiagramId());
        Assert.assertEquals(Integer.valueOf(0), created.getDeploymentId());
        Assert.assertEquals(Integer.valueOf(0), created.getAttemptNo());
        Assert.assertEquals(Integer.valueOf(0), created.getParentJobId());
        Assert.assertEquals(Integer.valueOf(0), created.getClusterId());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsMissingDiagramInsteadOfUsingSentinelId() {
        JobService service = new JobService();

        service.create(null, null, Job.TRIGGER_MANUAL,
                DPUtil.objectNode(), DPUtil.objectNode(), 1);
    }

}
