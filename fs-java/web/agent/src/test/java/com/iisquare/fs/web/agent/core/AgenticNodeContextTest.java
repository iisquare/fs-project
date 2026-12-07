package com.iisquare.fs.web.agent.core;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import org.junit.Assert;
import org.junit.Test;

import java.util.LinkedHashMap;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class AgenticNodeContextTest {

    @Test
    public void disabledSandboxDoesNotExposeRuntimeCapabilities() {
        SandboxProperties properties = mock(SandboxProperties.class);
        when(properties.isEnabled()).thenReturn(false);
        AgenticRuntime runtime = new AgenticRuntime();
        runtime.sandboxProperties = properties;

        ObjectNode data = DPUtil.objectNode();
        data.put("type", "LLM");
        data.put("sandboxEnabled", true);
        data.put("sandboxName", "sandbox_exec");
        data.put("skillEnabled", true);
        data.put("skillName", "shared_skill");
        data.putArray("tools");
        ObjectNode node = DPUtil.objectNode();
        node.set("data", data);

        AgenticNodeContext context = new AgenticNodeContext(runtime, null, null, node,
                DPUtil.objectNode(), new LinkedHashMap<>(), new LinkedHashMap<>(), DPUtil.arrayNode());
        ArrayNode tools = context.effectiveTools(data);

        Assert.assertTrue(tools.isEmpty());
        ArrayNode invocationTools = context.invocationTools(data);
        Assert.assertEquals(2, invocationTools.size());
        Assert.assertEquals("sandbox", invocationTools.at("/0/kind").asText());
        Assert.assertEquals("shared_skill", invocationTools.at("/1/kind").asText());
    }
}
