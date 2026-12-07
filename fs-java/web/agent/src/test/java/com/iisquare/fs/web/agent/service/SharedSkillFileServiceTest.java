package com.iisquare.fs.web.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.sandbox.SandboxControlClient;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import org.junit.Assert;
import org.junit.Test;

import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SharedSkillFileServiceTest {

    @Test
    public void installedTopLevelDirectoryRequiresUninstallBeforeDelete() {
        SharedSkillFileService service = service();
        Assert.assertThrows(IllegalStateException.class, () -> service.delete("文档转换"));
    }

    @Test
    public void filesInsideInstalledDirectoryRemainManageable() {
        SharedSkillFileService service = service();
        JsonNode expected = DPUtil.objectNode();
        when(service.client.sharedFileDelete("文档转换/SKILL.md")).thenReturn(expected);

        Assert.assertSame(expected, service.delete("文档转换/SKILL.md"));
        verify(service.client).sharedFileDelete("文档转换/SKILL.md");
    }

    private SharedSkillFileService service() {
        SharedSkillFileService service = new SharedSkillFileService();
        service.properties = mock(SandboxProperties.class);
        service.client = mock(SandboxControlClient.class);
        service.sharedSkillService = mock(SharedSkillService.class);
        when(service.properties.isEnabled()).thenReturn(true);
        when(service.sharedSkillService.installedDirectoryNames()).thenReturn(Set.of("文档转换"));
        return service;
    }
}
