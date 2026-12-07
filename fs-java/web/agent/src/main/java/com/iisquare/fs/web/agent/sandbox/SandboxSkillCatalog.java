package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.entity.Skill;
import com.iisquare.fs.web.agent.entity.SkillVersion;
import com.iisquare.fs.web.agent.service.SharedSkillService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class SandboxSkillCatalog {

    @Autowired
    SharedSkillService sharedSkillService;
    @Autowired
    SandboxSkillArtifactService artifacts;

    public ArrayNode mountable(Set<Integer> roleIds) {
        ArrayNode result = DPUtil.arrayNode();
        List<SharedSkillService.Target> targets = sharedSkillService.accessible(roleIds);
        Map<Integer, String> names = new LinkedHashMap<>();
        for (SharedSkillService.Target target : targets) {
            names.put(target.skill().getId(), DPUtil.parseString(target.skill().getName()));
        }
        Map<Integer, String> mountNames = SkillMountNames.resolve(names);
        for (SharedSkillService.Target target : targets) {
            Skill skill = target.skill();
            SkillVersion version = target.version();
            String name = mountNames.get(skill.getId());
            result.add(artifacts.mountSpec(skill, version, name, target.generation()));
        }
        return result;
    }
}
