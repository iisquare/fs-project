package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.entity.Skill;
import com.iisquare.fs.web.agent.entity.SkillVersion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/** 管理端安装共享技能时，将固定版本物化到全局共享卷。 */
@Service
public class SandboxSkillInstaller {

    @Autowired
    SandboxProperties properties;
    @Autowired
    SandboxControlClient client;
    @Autowired
    SandboxSkillArtifactService artifacts;

    public void install(Skill skill, SkillVersion version) {
        if (!properties.isEnabled()) throw new IllegalStateException("沙箱功能未启用");
        Map<Integer, String> names = new LinkedHashMap<>();
        names.put(skill.getId(), skill.getName());
        String name = SkillMountNames.resolve(names).get(skill.getId());
        ArrayNode skills = DPUtil.arrayNode();
        skills.add(artifacts.installSpec(skill, version, name));
        client.install(skills);
    }

    /** 从共享空间卸载技能时，同时删除共享卷里的同名技能目录。 */
    public void uninstall(Skill skill) {
        if (!properties.isEnabled()) throw new IllegalStateException("沙箱功能未启用");
        if (null == skill || null == skill.getId()) {
            throw new IllegalArgumentException("技能不存在，无法删除共享技能目录");
        }
        String name = SkillMountNames.directoryName(skill.getId(), skill.getName());
        client.sharedFileDelete(name);
    }
}
