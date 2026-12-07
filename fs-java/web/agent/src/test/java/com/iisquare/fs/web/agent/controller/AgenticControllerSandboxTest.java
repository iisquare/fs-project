package com.iisquare.fs.web.agent.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.sandbox.SandboxWorkspaceService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Assert;
import org.junit.Test;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class AgenticControllerSandboxTest {

    @Test
    public void disabledSandboxReturnsUnavailableForWorkspaceList() throws Exception {
        AgenticController controller = new AgenticController();
        SandboxProperties properties = mock(SandboxProperties.class);
        SandboxWorkspaceService workspaceService = mock(SandboxWorkspaceService.class);
        when(properties.isEnabled()).thenReturn(false);
        controller.sandboxProperties = properties;
        controller.sandboxWorkspaceService = workspaceService;

        JsonNode result = DPUtil.parseJSON(controller.workspaceListAction(
                Map.of(), mock(HttpServletRequest.class)));

        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_CODE, result.at("/code").asInt());
        verifyNoInteractions(workspaceService);
    }
}
