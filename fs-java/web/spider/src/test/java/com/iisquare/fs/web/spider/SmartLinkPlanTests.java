package com.iisquare.fs.web.spider;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.spider.core.Worker;
import com.iisquare.fs.web.spider.core.ZooJob;
import org.junit.Test;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SmartLinkPlanTests {

    @Test
    public void newLinkTest() {
        Set<String> newLinks = new LinkedHashSet<>();
        newLinks.add("https://example.com/new");
        Set<String> oldListLinks = new LinkedHashSet<>();
        oldListLinks.add("https://example.com/list");

        Worker.SmartLinkPlan plan = new Worker.SmartLinkPlan(newLinks, oldListLinks);

        assertEquals(2, plan.queueLinks().size());
        assertTrue(plan.queueLinks().contains("https://example.com/new"));
        assertTrue(plan.queueLinks().contains("https://example.com/list"));
    }

    @Test
    public void noNewLinkTest() {
        Set<String> oldListLinks = new LinkedHashSet<>();
        oldListLinks.add("https://example.com/list");

        Worker.SmartLinkPlan plan = new Worker.SmartLinkPlan(new LinkedHashSet<>(), oldListLinks);

        assertTrue(plan.queueLinks().isEmpty());
    }

    @Test
    public void collectExternalLinksDefaultsToTrueTest() {
        ZooJob job = new ZooJob();
        job.setTemplate(DPUtil.objectNode().putObject("params"));

        assertTrue(Worker.collectExternalLinks(job));

        job.template.withObject("/params").put("collectExternalLinks", "false");
        assertFalse(Worker.collectExternalLinks(job));
        job.template.withObject("/params").put("collectExternalLinks", "true");
        assertTrue(Worker.collectExternalLinks(job));
    }

    @Test
    public void taskDomainScopeTest() {
        ObjectNode task = DPUtil.objectNode().put("url", "https://Example.com/news/1");
        String domain = Worker.taskDomain(task);

        assertEquals("example.com", domain);
        assertTrue(Worker.isSameDomain(domain, "https://example.com/detail?id=1"));
        assertTrue(Worker.isSameDomain(domain, "http://example.com:8080/detail"));
        assertFalse(Worker.isSameDomain(domain, "https://www.example.com/detail"));
        assertFalse(Worker.isSameDomain(domain, "https://other.example.org/detail"));
        assertFalse(Worker.isSameDomain("", "https://example.com/detail"));
    }

    @Test
    public void broadLinkScopeTest() {
        Set<String> links = new LinkedHashSet<>();
        links.add("https://example.com/news/1");
        links.add("https://other.com/news/2");

        assertEquals(Set.of("https://example.com/news/1"), Worker.scopeLinks(links, false, "example.com"));
        assertEquals(links, Worker.scopeLinks(links, true, "example.com"));
    }
}
