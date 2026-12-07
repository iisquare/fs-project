package com.iisquare.fs.web.agent.react;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.core.AgenticRuntime;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxControlClient;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.sandbox.SandboxSkillCatalog;
import com.iisquare.fs.web.agent.service.ToolDescriptionService;
import org.junit.Assert;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;

import static org.mockito.Mockito.*;

public class SandboxExecToolTest {

    @Test
    public void disabledSandboxReturnsUnavailableWithoutCallingControl() {
        SandboxExecTool tool = new SandboxExecTool();
        SandboxProperties properties = mock(SandboxProperties.class);
        SandboxControlClient client = mock(SandboxControlClient.class);
        SandboxSkillCatalog catalog = mock(SandboxSkillCatalog.class);
        tool.properties = properties;
        tool.client = client;
        tool.skillCatalog = catalog;
        when(properties.isEnabled()).thenReturn(false);
        ObjectNode item = DPUtil.objectNode();
        item.put("kind", "sandbox");
        item.put("name", "sandbox_exec");

        AgenticToolService tools = new AgenticToolService();
        tools.toolList = List.of(tool);
        tools.toolDescriptionService = new ToolDescriptionService();
        tools.registry();
        Object result = tools.invoke(mock(AgenticRuntime.class), DPUtil.arrayNode().add(item),
                "sandbox_exec", new LinkedHashMap<>(), new LinkedHashMap<>(),
                new LinkedHashMap<>(), ToolResultFormatter.FORMAT_BRIEF);

        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_CODE,
                DPUtil.toJSON(result).at("/code").asInt());
        verifyNoInteractions(client, catalog);
    }
}
