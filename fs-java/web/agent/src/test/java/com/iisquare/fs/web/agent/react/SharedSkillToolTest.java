package com.iisquare.fs.web.agent.react;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.core.AgenticRuntime;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxControlClient;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.sandbox.SandboxSkillCatalog;
import org.junit.Assert;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class SharedSkillToolTest {

    @Test
    public void exposesIndependentSkillFunctionAndListsMountedSkills() {
        SharedSkillTool tool = new SharedSkillTool();
        SandboxProperties properties = mock(SandboxProperties.class);
        SandboxControlClient client = mock(SandboxControlClient.class);
        SandboxSkillCatalog catalog = mock(SandboxSkillCatalog.class);
        tool.properties = properties;
        tool.client = client;
        tool.skillCatalog = catalog;
        when(properties.isEnabled()).thenReturn(true);

        ObjectNode item = DPUtil.objectNode();
        item.put("name", "shared_skill");
        ObjectNode definition = tool.definition(item);
        Assert.assertEquals("shared_skill", definition.at("/function/name").asText());
        Assert.assertEquals("list", definition.at("/function/parameters/properties/action/enum/0").asText());
        Assert.assertEquals("invoke", definition.at("/function/parameters/properties/action/enum/3").asText());

        AgenticRuntime runtime = mock(AgenticRuntime.class);
        Map<String, Object> system = new LinkedHashMap<>();
        system.put("userId", "1");
        system.put("roleIds", "1");
        when(runtime.system()).thenReturn(system);
        ArrayNode skills = DPUtil.arrayNode();
        when(catalog.mountable(any())).thenReturn(skills);
        ObjectNode listed = DPUtil.objectNode();
        listed.putArray("skills").addObject().put("name", "文档转换");
        when(client.listSkills(1)).thenReturn(listed);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("action", "list");

        Object result = tool.invoke(runtime, item, args, new LinkedHashMap<>(), new LinkedHashMap<>());

        Assert.assertSame(listed, result);
        verify(client).ensure(1, skills);
        verify(client).listSkills(1);
    }

    @Test
    public void disabledSandboxReturnsUnavailableWithoutCallingControl() {
        SharedSkillTool tool = new SharedSkillTool();
        SandboxProperties properties = mock(SandboxProperties.class);
        SandboxControlClient client = mock(SandboxControlClient.class);
        SandboxSkillCatalog catalog = mock(SandboxSkillCatalog.class);
        tool.properties = properties;
        tool.client = client;
        tool.skillCatalog = catalog;
        when(properties.isEnabled()).thenReturn(false);
        ObjectNode item = DPUtil.objectNode();
        item.put("name", "shared_skill");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("action", "list");

        Object result = tool.invoke(mock(AgenticRuntime.class), item, args,
                new LinkedHashMap<>(), new LinkedHashMap<>());

        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_CODE,
                DPUtil.toJSON(result).at("/code").asInt());
        verifyNoInteractions(client, catalog);
    }

}
