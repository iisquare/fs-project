package com.iisquare.fs.web.agent.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.service.SharedSkillFileService;
import com.iisquare.fs.web.core.rbac.Permission;
import org.junit.Assert;
import org.junit.Test;

import java.util.Collections;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class SharedSkillFileControllerTest {

    @Test
    public void sharedSkillFilesUseDedicatedRolePermissions() throws Exception {
        assertPermission("listAction", "agent:skill:");
        assertPermission("downloadAction", "agent:skill:");
        assertPermission("mkdirAction", "agent:skill:modify");
        assertPermission("uploadAction", "agent:skill:modify");
        assertPermission("copyAction", "agent:skill:modify");
        assertPermission("moveAction", "agent:skill:modify");
        assertPermission("deleteAction", "agent:skill:delete");
    }

    @Test
    public void disabledSandboxReturnsUnavailableInsteadOfCallingFileService() {
        SharedSkillFileController controller = new SharedSkillFileController();
        SandboxProperties properties = mock(SandboxProperties.class);
        SharedSkillFileService fileService = mock(SharedSkillFileService.class);
        when(properties.isEnabled()).thenReturn(false);
        controller.sandboxProperties = properties;
        controller.fileService = fileService;

        JsonNode result = DPUtil.parseJSON(controller.listAction(Collections.emptyMap()));

        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_CODE, result.at("/code").asInt());
        verifyNoInteractions(fileService);
    }

    private void assertPermission(String method, String expected) throws Exception {
        Permission permission = java.util.Arrays.stream(SharedSkillFileController.class.getMethods())
                .filter(item -> item.getName().equals(method))
                .findFirst()
                .orElseThrow()
                .getAnnotation(Permission.class);
        Assert.assertNotNull(permission);
        Assert.assertArrayEquals(new String[]{expected}, permission.value());
    }
}
