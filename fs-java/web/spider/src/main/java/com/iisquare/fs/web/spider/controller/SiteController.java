package com.iisquare.fs.web.spider.controller;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.core.rbac.Permission;
import com.iisquare.fs.web.core.rbac.PermitRpc;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import com.iisquare.fs.web.spider.entity.Site;
import com.iisquare.fs.web.spider.service.SiteService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/site")
public class SiteController extends PermitControllerBase {

    @Autowired
    SiteService siteService;

    @RequestMapping("/info")
    @Permission("")
    public String infoAction(@RequestParam Map<?, ?> param) {
        int id = DPUtil.parseInt(param.get("id"));
        Site info = siteService.info(id);
        if (null == info) {
            return ApiUtil.echoResult(0, null, DPUtil.objectNode());
        }
        return ApiUtil.echoResult(0, null, info);
    }

    @RequestMapping("/list")
    @Permission("")
    public String listAction(@RequestBody Map<String, Object> param) {
        ObjectNode result = siteService.search(param, DPUtil.buildMap("withUserInfo", true, "withStatusText", true));
        return ApiUtil.echoResult(0, null, result);
    }

    @RequestMapping("/save")
    @Permission({"add", "modify"})
    public String saveAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        Map<String, Object> result = siteService.save(param, request);
        return ApiUtil.echoResult(result);
    }

    @RequestMapping("/delete")
    @Permission
    public String deleteAction(@RequestBody Map<?, ?> param) {
        List<Integer> ids = DPUtil.parseIntList(param.get("ids"));
        return ApiUtil.echoResult(siteService.remove(ids));
    }

    @RequestMapping("/config")
    @Permission("")
    public String configAction(ModelMap model) {
        model.put("status", siteService.status());
        model.put("fetchModes", siteService.fetchModes());
        model.put("browserWaitModes", siteService.browserWaitModes());
        model.put("sorts", siteService.sorts());
        return ApiUtil.echoResult(0, null, model);
    }

    /**
     * site.backend 内部调用：同步入口/规则到模板，并可选立即启动采集作业。
     */
    @RequestMapping("/sync")
    @PermitRpc
    public String syncAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        return ApiUtil.echoResult(siteService.sync(param, request));
    }

    @RequestMapping("/sync/prepare")
    @PermitRpc
    public String prepareSyncAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(siteService.prepare(param));
    }

    @RequestMapping("/sync/publish")
    @PermitRpc
    public String publishSyncAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        return ApiUtil.echoResult(siteService.publish(param, request));
    }

    @RequestMapping("/sync/tasks")
    @PermitRpc
    public String tasksSyncAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(siteService.tasks(param));
    }

}
