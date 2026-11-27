package com.iisquare.fs.web.cron.controller;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import com.iisquare.fs.web.core.rbac.Permission;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import com.iisquare.fs.web.cron.service.RpcService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * RPC作业管理入口。业务服务仍通过 /rpc/* 接口自动注册和触发RPC作业。
 */
@RestController
@RequestMapping("/rpcJob")
public class RpcJobController extends PermitControllerBase {

    @Autowired
    RpcService rpcService;
    @Autowired
    DefaultRbacService rbacService;

    @PostMapping("/list")
    @Permission("cron:job:")
    public String listAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(rpcService.searchJobs(param));
    }

    @PostMapping("/info")
    @Permission("cron:job:")
    public String infoAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(rpcService.infoJob(param));
    }

    @PostMapping("/save")
    @Permission({"cron:job:add", "cron:job:modify"})
    public String saveAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(rpcService.sync(param));
    }

    @PostMapping("/trigger")
    @Permission("cron:job:")
    public String triggerAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(rpcService.trigger(param));
    }

    @PostMapping("/command")
    @Permission("cron:job:")
    public String commandAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        if (!rbacService.hasPermit(request, "cron", "job", "modify")
                && !rbacService.hasPermit(request, "cron", "job", "add")) {
            return ApiUtil.echoResult(9403, null, null);
        }
        return ApiUtil.echoResult(rpcService.commandJob(param));
    }

    @PostMapping("/delete")
    @Permission("cron:job:delete")
    public String deleteAction(@RequestBody Map<?, ?> param) {
        return ApiUtil.echoResult(rpcService.delete(param));
    }

}
