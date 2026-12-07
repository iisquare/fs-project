package com.iisquare.fs.web.agent.sandbox;

import com.iisquare.fs.web.agent.entity.Skill;
import org.junit.Assert;
import org.junit.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SandboxSkillInstallerTest {

    @Test
    public void uninstallDeletesDirectoryResolvedFromSkill() {
        SandboxSkillInstaller installer = new SandboxSkillInstaller();
        installer.properties = mock(SandboxProperties.class);
        installer.client = mock(SandboxControlClient.class);
        when(installer.properties.isEnabled()).thenReturn(true);
        Skill skill = Skill.builder().id(11).name("文档转换").build();

        installer.uninstall(skill);

        verify(installer.client).sharedFileDelete("文档转换");
    }

    @Test
    public void uninstallRejectsMissingSkill() {
        SandboxSkillInstaller installer = new SandboxSkillInstaller();
        installer.properties = mock(SandboxProperties.class);
        installer.client = mock(SandboxControlClient.class);
        when(installer.properties.isEnabled()).thenReturn(true);

        Assert.assertThrows(IllegalArgumentException.class, () -> installer.uninstall(null));
    }
}
