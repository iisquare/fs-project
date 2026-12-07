package com.iisquare.fs.web.agent.controller;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.service.SharedSkillService;
import com.iisquare.fs.web.core.rbac.Permission;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 共享技能空间：管理端安装、查询和卸载，技能授权角色决定用户 runtime 的挂载范围。 */
@RestController
@RequestMapping("/skillShared")
public class SharedSkillController extends PermitControllerBase {

    @Autowired
    SharedSkillService sharedSkillService;
    @Autowired
    SandboxProperties sandboxProperties;

    @RequestMapping("/list")
    @Permission("agent:skill:")
    public String listAction() {
        return ApiUtil.echoResult(sharedSkillService.list());
    }

    @RequestMapping("/install")
    @Permission("agent:skill:add")
    public String installAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        int skillId = DPUtil.parseInt(param.get("skillId"));
        int versionId = DPUtil.parseInt(param.get("versionId"));
        return ApiUtil.echoResult(sharedSkillService.install(skillId, versionId, request));
    }

    @RequestMapping("/remove")
    @Permission("agent:skill:delete")
    public String removeAction(@RequestBody Map<?, ?> param) {
        List<Integer> ids = DPUtil.parseIntList(param.get("ids"));
        return ApiUtil.echoResult(sharedSkillService.remove(ids));
    }

    @RequestMapping("/versions")
    @Permission("agent:skill:")
    public String versionsAction(@RequestBody Map<?, ?> param) {
        int skillId = DPUtil.parseInt(param.get("skillId"));
        return ApiUtil.echoResult(sharedSkillService.versions(skillId));
    }

}
