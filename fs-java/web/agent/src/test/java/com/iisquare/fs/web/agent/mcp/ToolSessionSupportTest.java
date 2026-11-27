package com.iisquare.fs.web.agent.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.core.AgentGatewayAuth;
import com.iisquare.fs.web.agent.entity.AgentApiKey;
import com.iisquare.fs.web.agent.service.AgentApiKeyService;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ToolSessionSupportTest {

    private ToolSessionSupport support;
    private DefaultRbacService rbacService;
    private AgentApiKeyService agentApiKeyService;

    @Before
    public void setUp() {
        support = new ToolSessionSupport();
        rbacService = mock(DefaultRbacService.class);
        agentApiKeyService = mock(AgentApiKeyService.class);
        support.rbacService = rbacService;
        support.agentApiKeyService = agentApiKeyService;
        support.gatewayAuth = new AgentGatewayAuth();
    }

    @After
    public void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    public void apiKeyInvocationUsesTraceContext() {
        MockHttpServletRequest request = request("agt_test");
        request.addHeader("x-trace-id", "trace-mcp-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        AgentApiKey key = AgentApiKey.builder().id(7).uid(3).build();
        ObjectNode identity = DPUtil.objectNode().put("id", 3);
        when(agentApiKeyService.authenticate("agt_test", request)).thenReturn(
                new AgentApiKeyService.AuthenticatedKey(key, 3, identity, "", false));
        AtomicReference<ToolSessionSupport.Invocation> captured = new AtomicReference<>();
        AtomicReference<String> activeTrace = new AtomicReference<>();

        String result = support.execute(invocation -> {
            captured.set(invocation);
            activeTrace.set(support.gatewayAuth.get().traceId());
            return "ok";
        });

        Assert.assertEquals("ok", result);
        Assert.assertEquals(3, captured.get().uid());
        Assert.assertEquals(7, captured.get().apiKeyId());
        Assert.assertEquals("api_key", captured.get().callerType());
        Assert.assertEquals("trace-mcp-1", captured.get().traceId());
        Assert.assertEquals("trace-mcp-1", activeTrace.get());
        Assert.assertNull(support.gatewayAuth.get());
    }

    @Test
    public void apiKeyWithUserSessionUsesProxyIdentity() {
        MockHttpServletRequest request = request("agt_test");
        request.addHeader("x-auth-token", "member-session");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        AgentApiKey key = AgentApiKey.builder().id(8).uid(3).build();
        ObjectNode identity = DPUtil.objectNode().put("id", 9);
        when(agentApiKeyService.authenticate("agt_test", request)).thenReturn(
                new AgentApiKeyService.AuthenticatedKey(key, 9, identity, "member-session", true));
        AtomicReference<ToolSessionSupport.Invocation> captured = new AtomicReference<>();

        support.execute(invocation -> {
            captured.set(invocation);
            return "ok";
        });

        Assert.assertEquals(9, captured.get().uid());
        Assert.assertEquals("user_proxy", captured.get().callerType());
        Assert.assertEquals("member-session", captured.get().session());
    }

    @Test
    public void invalidApiKeyFailsWithoutSessionFallback() {
        MockHttpServletRequest request = request("agt_invalid");
        request.addHeader("x-auth-token", "member-session");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(agentApiKeyService.authenticate("agt_invalid", request)).thenReturn(null);

        try {
            support.execute(invocation -> "unexpected");
            Assert.fail("无效 API Key 不应回退到登录会话");
        } catch (IllegalStateException expected) {
            Assert.assertTrue(expected.getMessage().contains("Agent API Key 无效"));
        }
    }

    @Test
    public void loginSessionRemainsSupportedWithoutApiKey() {
        MockHttpServletRequest request = request("");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        ObjectNode identity = DPUtil.objectNode().put("id", 5);
        when(rbacService.token(request)).thenReturn("member-session");
        when(rbacService.identityByToken("member-session")).thenReturn(identity);
        AtomicReference<ToolSessionSupport.Invocation> captured = new AtomicReference<>();

        support.execute(invocation -> {
            captured.set(invocation);
            return "ok";
        });

        Assert.assertEquals(5, captured.get().uid());
        Assert.assertEquals("session", captured.get().callerType());
        Assert.assertEquals("member-session", captured.get().session());
    }

    private MockHttpServletRequest request(String apiKey) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (!apiKey.isEmpty()) request.addHeader("x-api-key", apiKey);
        return request;
    }

}
