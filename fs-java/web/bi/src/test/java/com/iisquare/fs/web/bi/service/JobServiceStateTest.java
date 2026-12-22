package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.entity.Job;
import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.Set;

public class JobServiceStateTest {

    @Test
    public void mapsResumableAndLostRemoteStatesWithoutCollapsingThem() {
        JobService service = new JobService();

        Assert.assertEquals(Job.STATE_PAUSED, service.mapState("SUSPENDED"));
        Assert.assertEquals(Job.STATE_RECOVERING, service.mapState("RESTARTING"));
        Assert.assertEquals(Job.STATE_LOST, service.mapState("NOT_FOUND"));
        Assert.assertTrue(service.isTerminal(Job.STATE_LOST));
        Assert.assertFalse(service.isTerminal(Job.STATE_PAUSED));
        Assert.assertTrue(service.isActive(Job.STATE_PAUSED));
    }

    @Test
    public void marksOldActiveJobsAsStaleAndFreshJobsAsHealthy() {
        JobService service = new JobService();
        service.staleTimeout = 180000L;
        long now = System.currentTimeMillis();
        ObjectNode fresh = job(Job.STATE_RUNNING, now);
        ObjectNode stale = job(Job.STATE_RUNNING, now - 181000L);

        service.formatJob(fresh);
        service.formatJob(stale);

        Assert.assertEquals("HEALTHY", fresh.path("health").asText());
        Assert.assertEquals("STALE", stale.path("health").asText());
        Assert.assertEquals("状态待同步", stale.path("healthText").asText());
    }

    @Test
    public void exposesPausedAndLostDescriptions() {
        JobService service = new JobService();
        ObjectNode paused = job(Job.STATE_PAUSED, System.currentTimeMillis());
        ObjectNode lost = job(Job.STATE_LOST, System.currentTimeMillis());

        service.formatJob(paused);
        service.formatJob(lost);

        Assert.assertEquals("PAUSED", paused.path("health").asText());
        Assert.assertEquals("LOST", lost.path("health").asText());
        Assert.assertTrue(paused.path("messageText").asText().contains("暂停"));
        Assert.assertTrue(lost.path("messageText").asText().contains("恢复"));
    }

    @Test
    public void resolvesSingleAndMultipleStateFilters() {
        Assert.assertEquals(Set.of(Job.STATE_FAILED),
                JobService.resolveStates(Job.STATE_FAILED));
        Assert.assertEquals(Set.of(Job.STATE_FINISHED, Job.STATE_FAILED, Job.STATE_LOST),
                JobService.resolveStates(Arrays.asList(
                        Job.STATE_FINISHED, Job.STATE_FAILED, Job.STATE_LOST, Job.STATE_FAILED)));
        Assert.assertTrue(JobService.resolveStates(Arrays.asList("", "  ")).isEmpty());
    }

    @Test
    public void expandsActiveAndCombinesItWithConcreteStates() {
        Assert.assertEquals(Set.of(
                        Job.STATE_SUBMITTING, Job.STATE_RUNNING,
                        Job.STATE_PAUSED, Job.STATE_RECOVERING, Job.STATE_FINISHED),
                JobService.resolveStates(Arrays.asList("ACTIVE", Job.STATE_FINISHED, Job.STATE_RUNNING)));
    }

    private ObjectNode job(String state, long syncedTime) {
        ObjectNode node = DPUtil.objectNode();
        node.put("id", 1);
        node.put("state", state);
        node.put("result", "");
        node.put("outputs", "");
        node.put("alarm", "");
        node.put("startTime", syncedTime);
        node.put("updatedTime", syncedTime);
        node.put("syncedTime", syncedTime);
        return node;
    }

}
