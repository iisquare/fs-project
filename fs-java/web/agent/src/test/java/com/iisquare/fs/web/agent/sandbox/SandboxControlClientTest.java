package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.http.HttpRequest;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SandboxControlClientTest {

    private MockHttpServletRequest request;

    @Before
    public void setUp() {
        request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @After
    public void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    public void runtimeCreationRequestsCarryCurrentUserAccessToken() {
        SandboxProperties properties = mock(SandboxProperties.class);
        when(properties.isEnabled()).thenReturn(true);
        DefaultRbacService rbacService = mock(DefaultRbacService.class);
        when(rbacService.token(request)).thenReturn("user-access-token");
        CapturingClient client = new CapturingClient(properties);
        client.rbacService = rbacService;

        client.ensure(1, DPUtil.arrayNode());
        Assert.assertEquals("user-access-token", client.body.path("userAccessToken").asText());

        client.restart(1, DPUtil.arrayNode());
        Assert.assertEquals("user-access-token", client.body.path("userAccessToken").asText());

        client.ensureWorkspace(1);
        Assert.assertEquals("user-access-token", client.body.path("userAccessToken").asText());
    }

    @Test
    public void controlRequestsUseFsPrefixedAuthenticationHeader() {
        SandboxProperties properties = mock(SandboxProperties.class);
        when(properties.getControlToken()).thenReturn("control-token");
        CapturingClient client = new CapturingClient(properties);

        HttpRequest request = client.baseRequest("http://127.0.0.1:18080").build();

        Assert.assertEquals("control-token",
                request.headers().firstValue("X-FS-Sandbox-Control-Token").orElse(""));
        Assert.assertFalse(request.headers().firstValue("X-Sandbox-Control-Token").isPresent());
    }

    private static class CapturingClient extends SandboxControlClient {

        private ObjectNode body;

        private CapturingClient(SandboxProperties properties) {
            super(properties);
        }

        @Override
        protected JsonNode request(String method, String path, ObjectNode body, String contentType) {
            this.body = body;
            return DPUtil.objectNode();
        }
    }
}
