package com.iisquare.fs.web.agent.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.service.SharedSkillService;
import com.iisquare.fs.web.core.rbac.Permission;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Assert;
import org.junit.Test;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class SharedSkillControllerTest {

    @Test
    public void sharedSkillEndpointsReuseSkillPermissions() throws Exception {
        assertPermission("listAction", "agent:skill:");
        assertPermission("installAction", "agent:skill:add");
        assertPermission("removeAction", "agent:skill:delete");
        assertPermission("versionsAction", "agent:skill:");
    }

    @Test
    public void disabledSandboxReturnsUnavailableForInstall() {
        SharedSkillController controller = new SharedSkillController();
        SandboxProperties properties = mock(SandboxProperties.class);
        SharedSkillService service = mock(SharedSkillService.class);
        when(properties.isEnabled()).thenReturn(false);
        controller.sandboxProperties = properties;
        controller.sharedSkillService = service;

        JsonNode result = DPUtil.parseJSON(controller.installAction(
                Map.of(), mock(HttpServletRequest.class)));

        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_CODE, result.at("/code").asInt());
        verifyNoInteractions(service);
    }

    private void assertPermission(String method, String expected) throws Exception {
        Permission permission = java.util.Arrays.stream(SharedSkillController.class.getMethods())
                .filter(item -> item.getName().equals(method))
                .findFirst()
                .orElseThrow()
                .getAnnotation(Permission.class);
        Assert.assertNotNull(permission);
        Assert.assertArrayEquals(new String[]{expected}, permission.value());
    }

}
