package com.iisquare.fs.web.agent.service;

import com.iisquare.fs.web.agent.dao.SharedSkillDao;
import com.iisquare.fs.web.agent.entity.SharedSkill;
import com.iisquare.fs.web.agent.entity.Skill;
import com.iisquare.fs.web.agent.entity.SkillVersion;
import com.iisquare.fs.web.agent.sandbox.SandboxSkillInstaller;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SharedSkillServiceTest {

    @Test
    public void accessibleSkillsAreFilteredByCurrentRoles() {
        SharedSkillService service = new SharedSkillService();
        SharedSkillDao sharedDao = mock(SharedSkillDao.class);
        SkillService skills = mock(SkillService.class);
        SkillVersionService versions = mock(SkillVersionService.class);
        service.sharedSkillDao = sharedDao;
        service.skillService = skills;
        service.versionService = versions;

        SharedSkill first = SharedSkill.builder().id(1).skillId(11).versionId(101).build();
        SharedSkill second = SharedSkill.builder().id(2).skillId(22).versionId(202).build();
        when(sharedDao.findAll()).thenReturn(Arrays.asList(first, second));
        when(skills.info(11)).thenReturn(skill(11, "文档转换", "1"));
        when(skills.info(22)).thenReturn(skill(22, "合同审查", "2"));
        SkillVersion version = SkillVersion.builder()
                .id(101).skillId(11).fileId("file-1").status(1).build();
        when(versions.info(101)).thenReturn(version);

        List<SharedSkillService.Target> targets = service.accessible(new LinkedHashSet<>(Collections.singletonList(1)));

        Assert.assertEquals(1, targets.size());
        Assert.assertEquals(Integer.valueOf(11), targets.get(0).skill().getId());
        Assert.assertEquals(Integer.valueOf(101), targets.get(0).version().getId());
    }

    @Test
    public void emptyRoleConfigurationAllowsEveryUser() {
        SharedSkillService service = new SharedSkillService();
        SharedSkillDao sharedDao = mock(SharedSkillDao.class);
        SkillService skills = mock(SkillService.class);
        SkillVersionService versions = mock(SkillVersionService.class);
        service.sharedSkillDao = sharedDao;
        service.skillService = skills;
        service.versionService = versions;

        when(sharedDao.findAll()).thenReturn(Arrays.asList(
                SharedSkill.builder().id(1).skillId(11).versionId(101).build(),
                SharedSkill.builder().id(2).skillId(22).versionId(202).build()
        ));
        when(skills.info(11)).thenReturn(skill(11, "空角色", ""));
        when(skills.info(22)).thenReturn(skill(22, "空值角色", null));
        when(versions.info(101)).thenReturn(
                SkillVersion.builder().id(101).skillId(11).fileId("file-1").status(1).build());
        when(versions.info(202)).thenReturn(
                SkillVersion.builder().id(202).skillId(22).fileId("file-2").status(1).build());

        Assert.assertEquals(2, service.accessible(Collections.emptySet()).size());
        Assert.assertEquals(2, service.accessible(
                new LinkedHashSet<>(Arrays.asList(1, 9))).size());
    }

    @Test
    public void disabledSandboxHidesEverySharedSkill() {
        SharedSkillService service = new SharedSkillService();
        SandboxProperties properties = mock(SandboxProperties.class);
        when(properties.isEnabled()).thenReturn(false);
        service.sandboxProperties = properties;

        Assert.assertTrue(service.accessible(Collections.emptySet()).isEmpty());
        Assert.assertTrue(service.authorizedRows(Collections.emptySet()).isEmpty());
    }

    @Test
    public void disabledSandboxKeepsSharedSkillManagementListAvailable() {
        SharedSkillService service = new SharedSkillService();
        SharedSkillDao sharedDao = mock(SharedSkillDao.class);
        SandboxProperties properties = mock(SandboxProperties.class);
        when(properties.isEnabled()).thenReturn(false);
        when(sharedDao.findAll(any(org.springframework.data.domain.Sort.class)))
                .thenReturn(Collections.emptyList());
        service.sharedSkillDao = sharedDao;
        service.rbacService = mock(com.iisquare.fs.web.core.rbac.DefaultRbacService.class);
        service.sandboxProperties = properties;

        Assert.assertEquals(0, service.list().get("code"));
    }

    @Test
    public void installMaterializesPinnedVersionBeforeSaving() {
        SharedSkillService service = new SharedSkillService();
        SharedSkillDao sharedDao = mock(SharedSkillDao.class);
        SkillService skills = mock(SkillService.class);
        SkillVersionService versions = mock(SkillVersionService.class);
        SandboxSkillInstaller installer = mock(SandboxSkillInstaller.class);
        service.sharedSkillDao = sharedDao;
        service.skillService = skills;
        service.versionService = versions;
        service.sandboxSkillInstaller = installer;
        service.rbacService = mock(com.iisquare.fs.web.core.rbac.DefaultRbacService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        Skill skill = skill(11, "文档转换", "1");
        SkillVersion version = SkillVersion.builder()
                .id(101).skillId(11).name("1.2").fileId("file-1").status(1).build();
        when(skills.info(11)).thenReturn(skill);
        when(versions.info(101)).thenReturn(version);
        when(sharedDao.findBySkillId(11)).thenReturn(Optional.empty());
        when(sharedDao.saveAndFlush(any(SharedSkill.class))).thenAnswer(invocation -> {
            SharedSkill saved = invocation.getArgument(0);
            saved.setId(1);
            return saved;
        });
        when(service.rbacService.uid(request)).thenReturn(7);

        service.install(11, 101, request);

        verify(installer).install(skill, version);
        ArgumentCaptor<SharedSkill> saved = ArgumentCaptor.forClass(SharedSkill.class);
        verify(sharedDao).saveAndFlush(saved.capture());
        Assert.assertEquals(Integer.valueOf(101), saved.getValue().getVersionId());
    }

    @Test
    public void removeDeletesSharedDirectoryBeforeInstallRecord() {
        SharedSkillService service = new SharedSkillService();
        SharedSkillDao sharedDao = mock(SharedSkillDao.class);
        SkillService skills = mock(SkillService.class);
        SandboxSkillInstaller installer = mock(SandboxSkillInstaller.class);
        service.sharedSkillDao = sharedDao;
        service.skillService = skills;
        service.sandboxSkillInstaller = installer;
        SharedSkill info = SharedSkill.builder().id(1).skillId(11).versionId(101).build();
        Skill skill = skill(11, "文档转换", "1");
        when(sharedDao.findAllById(Collections.singletonList(1)))
                .thenReturn(Collections.singletonList(info));
        when(skills.info(11)).thenReturn(skill);

        service.remove(Collections.singletonList(1));

        InOrder calls = inOrder(installer, sharedDao);
        calls.verify(installer).uninstall(skill);
        calls.verify(sharedDao).delete(info);
    }

    @Test
    public void removeKeepsInstallRecordWhenSharedDirectoryDeleteFails() {
        SharedSkillService service = new SharedSkillService();
        SharedSkillDao sharedDao = mock(SharedSkillDao.class);
        SkillService skills = mock(SkillService.class);
        SandboxSkillInstaller installer = mock(SandboxSkillInstaller.class);
        service.sharedSkillDao = sharedDao;
        service.skillService = skills;
        service.sandboxSkillInstaller = installer;
        SharedSkill info = SharedSkill.builder().id(1).skillId(11).versionId(101).build();
        Skill skill = skill(11, "文档转换", "1");
        when(sharedDao.findAllById(Collections.singletonList(1)))
                .thenReturn(Collections.singletonList(info));
        when(skills.info(11)).thenReturn(skill);
        org.mockito.Mockito.doThrow(new IllegalStateException("delete failed"))
                .when(installer).uninstall(skill);

        Assert.assertEquals(1503, service.remove(Collections.singletonList(1)).get("code"));
        verify(sharedDao, never()).delete(any(SharedSkill.class));
    }

    private Skill skill(int id, String name, String roleIds) {
        return Skill.builder().id(id).name(name).roleIds(roleIds).status(1).sort(0).build();
    }

}
