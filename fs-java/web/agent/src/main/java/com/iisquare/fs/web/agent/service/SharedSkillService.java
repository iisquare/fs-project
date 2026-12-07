package com.iisquare.fs.web.agent.service;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.dao.SharedSkillDao;
import com.iisquare.fs.web.agent.entity.SharedSkill;
import com.iisquare.fs.web.agent.entity.Skill;
import com.iisquare.fs.web.agent.entity.SkillVersion;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.sandbox.SandboxSkillInstaller;
import com.iisquare.fs.web.agent.sandbox.SkillMountNames;
import com.iisquare.fs.web.agent.service.SkillService;
import com.iisquare.fs.web.agent.service.SkillVersionService;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.*;

/**
 * 共享技能空间：管理端安装技能时固定版本并完成共享卷物化，用户 runtime 只挂载已安装版本。
 *
 * 技能发布新版本不会自动影响已安装记录，必须重新安装。用户能看到的技能集合
 * 始终由共享空间安装状态、固定版本和技能角色授权共同决定。
 */
@Service
public class SharedSkillService {

    @Autowired
    SharedSkillDao sharedSkillDao;
    @Autowired
    SkillService skillService;
    @Autowired
    SkillVersionService versionService;
    @Autowired
    DefaultRbacService rbacService;
    @Autowired
    SandboxSkillInstaller sandboxSkillInstaller;
    @Autowired(required = false)
    SandboxProperties sandboxProperties;

    /** 用户 runtime 的目标：技能与其安装时固定的版本。 */
    public record Target(Skill skill, SkillVersion version, long generation) {
    }

    public SharedSkill installed(Integer skillId) {
        if (null == skillId || skillId < 1) return null;
        return sharedSkillDao.findBySkillId(skillId).orElse(null);
    }

    /**
     * 安装到共享空间：先写入并校验安装记录，再物化共享卷；物化失败时回滚记录。
     * versionId 为空时选择当前最新启用版本；重复安装会切换到本次选定的版本。
     */
    @Transactional
    public Map<String, Object> install(Integer skillId, Integer versionId, HttpServletRequest request) {
        Skill skill = skillService.info(skillId);
        if (null == skill) return ApiUtil.result(404, "技能不存在", skillId);
        if (null == skill.getStatus() || 1 != skill.getStatus()) {
            return ApiUtil.result(1002, "技能未启用，不能安装到共享空间", skillId);
        }
        SkillVersion version = null == versionId || versionId < 1
                ? versionService.latestEnabledEntity(skillId) : versionService.info(versionId);
        if (null == version || !Objects.equals(skillId, version.getSkillId())) {
            return ApiUtil.result(1002, "技能版本不存在或不属于该技能", versionId);
        }
        if (null == version.getStatus() || 1 != version.getStatus()) {
            return ApiUtil.result(1002, "技能版本未启用", version.getId());
        }
        if (DPUtil.empty(version.getFileId())) {
            return ApiUtil.result(1002, "技能版本缺少包文件", version.getId());
        }
        String directoryName = SkillMountNames.directoryName(skillId, skill.getName());
        for (SharedSkill other : sharedSkillDao.findAll()) {
            if (Objects.equals(skillId, other.getSkillId())) continue;
            Skill otherSkill = skillService.info(other.getSkillId());
            if (null != otherSkill && directoryName.equals(
                    SkillMountNames.directoryName(otherSkill.getId(), otherSkill.getName()))) {
                return ApiUtil.result(1002, "技能目录名与已安装技能冲突", otherSkill.getName());
            }
        }
        int uid = rbacService.uid(request);
        long now = System.currentTimeMillis();
        SharedSkill info = installed(skillId);
        if (null == info) {
            info = SharedSkill.builder()
                    .skillId(skillId)
                    .versionId(version.getId())
                    .installedTime(now)
                    .installedUid(uid)
                    .updatedTime(now)
                    .updatedUid(uid)
                    .build();
        } else {
            info.setVersionId(version.getId());
            info.setUpdatedTime(now);
            info.setUpdatedUid(uid);
        }
        // 先刷库可让缺列、唯一键等数据库错误在解压前暴露，避免“文件已安装但列表无记录”。
        try {
            info = sharedSkillDao.saveAndFlush(info);
        } catch (RuntimeException e) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return ApiUtil.result(1503, "共享技能安装记录保存失败，未执行文件安装",
                    DPUtil.parseString(e.getMessage()));
        }
        try {
            sandboxSkillInstaller.install(skill, version);
        } catch (RuntimeException e) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return ApiUtil.result(1503, "共享技能文件安装失败，安装记录已回滚",
                    DPUtil.parseString(e.getMessage()));
        }
        return ApiUtil.result(0, null, row(info, skill, version, null));
    }

    /** 从共享空间卸载：删除共享卷中的同名技能目录，并删除安装关系；技能和版本记录保留。 */
    @Transactional
    public Map<String, Object> remove(List<Integer> ids) {
        if (null == ids || ids.isEmpty()) return ApiUtil.result(0, null, 0);
        List<SharedSkill> installed = sharedSkillDao.findAllById(ids);
        for (SharedSkill info : installed) {
            Skill skill = skillService.info(info.getSkillId());
            if (null == skill) continue;
            try {
                sandboxSkillInstaller.uninstall(skill);
            } catch (RuntimeException e) {
                return ApiUtil.result(1503, "共享技能文件删除失败，安装记录已保留",
                        DPUtil.parseString(e.getMessage()));
            }
        }
        long removed = 0;
        for (SharedSkill info : installed) {
            sharedSkillDao.delete(info);
            removed++;
        }
        return ApiUtil.result(0, null, removed);
    }

    /** 删除技能时同步移除共享安装关系，避免留下不可解析的孤立记录。 */
    @Transactional
    public long removeBySkillId(Integer skillId) {
        return null == skillId || skillId < 1 ? 0 : sharedSkillDao.deleteBySkillId(skillId);
    }

    /** 管理端列表：共享空间当前安装的全部技能及其固定版本。 */
    public Map<String, Object> list() {
        List<SharedSkill> installed = sharedSkillDao.findAll(
                Sort.by(Sort.Order.desc("installedTime"), Sort.Order.desc("id")));
        ArrayNode rows = DPUtil.arrayNode();
        for (SharedSkill info : installed) {
            Skill skill = skillService.info(info.getSkillId());
            SkillVersion version = null == skill || null == info.getVersionId()
                    ? null : versionService.info(info.getVersionId());
            rows.add(row(info, skill, version, null));
        }
        rbacService.fillInfos(rows);
        ObjectNode result = DPUtil.objectNode();
        result.set("rows", rows);
        return ApiUtil.result(0, null, result);
    }

    /** 安装或换版本时可选的启用版本。 */
    public Map<String, Object> versions(Integer skillId) {
        Skill skill = skillService.info(skillId);
        if (null == skill) return ApiUtil.result(404, "技能不存在", skillId);
        if (null == skill.getStatus() || 1 != skill.getStatus()) {
            return ApiUtil.result(1002, "技能未启用", skillId);
        }
        ArrayNode rows = DPUtil.arrayNode();
        for (SkillVersion version : versionService.enabled(skillId)) {
            if (DPUtil.empty(version.getFileId())) continue;
            ObjectNode row = rows.addObject();
            row.put("id", version.getId());
            row.put("skillId", skillId);
            row.put("name", DPUtil.parseString(version.getName()));
            row.put("description", DPUtil.parseString(version.getDescription()));
            row.put("fileSize", null == version.getFileSize() ? 0L : version.getFileSize());
            row.put("createdTime", null == version.getCreatedTime() ? 0L : version.getCreatedTime());
        }
        ObjectNode result = DPUtil.objectNode();
        result.put("skillId", skillId);
        result.put("skillName", DPUtil.parseString(skill.getName()));
        result.set("rows", rows);
        return ApiUtil.result(0, null, result);
    }

    /**
     * 当前角色可用的共享技能：已安装 + 技能启用 + 角色命中 + 固定版本仍启用且有包文件。
     * 用户角色变化无需重装技能，下一次解析会自然得到不同技能集合；版本不会自动变化。
     */
    public List<Target> accessible(Set<Integer> roles) {
        if (!sandboxEnabled()) return new ArrayList<>();
        Set<Integer> roleSet = null == roles ? Collections.emptySet() : roles;
        List<Target> result = new ArrayList<>();
        List<SharedSkill> installed = sharedSkillDao.findAll();
        List<Integer> skillIds = new ArrayList<>();
        for (SharedSkill item : installed) {
            if (null != item.getSkillId() && item.getSkillId() > 0) skillIds.add(item.getSkillId());
        }
        Map<Integer, Skill> skills = new LinkedHashMap<>();
        for (Integer skillId : skillIds) {
            Skill skill = skillService.info(skillId);
            if (null != skill) skills.put(skill.getId(), skill);
        }
        for (SharedSkill item : installed) {
            Skill skill = skills.get(item.getSkillId());
            if (!authorized(skill, roleSet)) continue;
            SkillVersion version = null == item.getVersionId()
                    ? null : versionService.info(item.getVersionId());
            if (null == version || !Objects.equals(skill.getId(), version.getSkillId())
                    || null == version.getStatus() || 1 != version.getStatus()
                    || DPUtil.empty(version.getFileId())) continue;
            result.add(new Target(skill, version, null == item.getUpdatedTime() ? 0L : item.getUpdatedTime()));
        }
        result.sort(Comparator
                .comparing((Target item) -> null == item.skill().getSort() ? 0 : item.skill().getSort())
                .reversed()
                .thenComparing(item -> item.skill().getId(), Comparator.reverseOrder()));
        return result;
    }

    /** 共享 PVC 顶层中受安装记录保护的技能目录名。 */
    public Set<String> installedDirectoryNames() {
        Set<String> result = new LinkedHashSet<>();
        for (SharedSkill item : sharedSkillDao.findAll()) {
            Skill skill = skillService.info(item.getSkillId());
            if (null != skill) {
                result.add(SkillMountNames.directoryName(skill.getId(), skill.getName()));
            }
        }
        return result;
    }

    /** 流程对话可 @ 的技能清单。 */
    public ArrayNode authorizedRows(Set<Integer> roles) {
        ArrayNode result = DPUtil.arrayNode();
        for (Target target : accessible(roles)) {
            Skill skill = target.skill();
            ObjectNode row = result.addObject();
            row.put("id", skill.getId());
            row.put("name", DPUtil.parseString(skill.getName()));
            row.put("description", DPUtil.parseString(skill.getDescription()));
            row.put("token", "skill:" + DPUtil.parseString(skill.getName()));
            row.put("versionId", target.version().getId());
            row.put("version", DPUtil.parseString(target.version().getName()));
        }
        return result;
    }

    protected boolean authorized(Skill skill, Set<Integer> roles) {
        if (null == skill || null == skill.getStatus() || 1 != skill.getStatus()) return false;
        // 未配置授权角色表示不限制：无论用户是否拥有角色，都可以使用。
        if (DPUtil.empty(skill.getRoleIds())) return true;
        Set<Integer> allowed = new LinkedHashSet<>(DPUtil.parseIntList(skill.getRoleIds()));
        return !allowed.isEmpty() && !Collections.disjoint(allowed, roles);
    }

    protected boolean sandboxEnabled() {
        return null == sandboxProperties || sandboxProperties.isEnabled();
    }

    protected ObjectNode row(SharedSkill info, Skill skill, SkillVersion installed, String error) {
        ObjectNode row = DPUtil.objectNode();
        row.put("id", info.getId());
        row.put("skillId", info.getSkillId());
        row.put("versionId", null == info.getVersionId() ? 0 : info.getVersionId());
        row.put("installedTime", null == info.getInstalledTime() ? 0L : info.getInstalledTime());
        row.put("updatedTime", null == info.getUpdatedTime() ? 0L : info.getUpdatedTime());
        if (null != skill) {
            row.put("skillName", DPUtil.parseString(skill.getName()));
            row.put("description", DPUtil.parseString(skill.getDescription()));
            row.put("skillStatus", null == skill.getStatus() ? 0 : skill.getStatus());
            row.set("roleIds", DPUtil.toJSON(DPUtil.parseIntList(skill.getRoleIds())));
        } else {
            row.put("skillName", "");
            row.put("description", "");
            row.put("skillStatus", 0);
            row.set("roleIds", DPUtil.arrayNode());
        }
        if (null != installed && !DPUtil.empty(installed.getFileId())) {
            ObjectNode version = row.putObject("installedVersion");
            version.put("id", installed.getId());
            version.put("name", DPUtil.parseString(installed.getName()));
            version.put("description", DPUtil.parseString(installed.getDescription()));
            version.put("fileSize", null == installed.getFileSize() ? 0L : installed.getFileSize());
        } else {
            row.putNull("installedVersion");
        }
        if (DPUtil.empty(error)) {
            if (null == skill) error = "技能不存在或已删除";
            else if (null == skill.getStatus() || 1 != skill.getStatus()) error = "技能已停用";
            else if (null == info.getVersionId() || info.getVersionId() < 1) {
                error = "安装记录未固定版本，请重新安装";
            } else if (null == installed) error = "安装版本不存在";
            else if (null == installed.getStatus() || 1 != installed.getStatus()) error = "安装版本已停用";
            else if (DPUtil.empty(installed.getFileId())) error = "安装版本缺少包文件";
        }
        row.put("error", DPUtil.parseString(error));
        return row;
    }

}
