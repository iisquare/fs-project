package com.iisquare.fs.web.flink.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import com.iisquare.fs.web.flink.service.BIService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/bi")
public class BIController extends PermitControllerBase {

    @Autowired
    BIService biService;

    @PostMapping("/dag")
    public String dagAction(@RequestBody Map<?, ?> param) {
        JsonNode diagram = DPUtil.toJSON(param);
        return ApiUtil.echoResult(biService.dag(diagram));
    }

    @RequestMapping("/clients")
    public String clientsAction(@RequestParam Map<?, ?> param) {
        return ApiUtil.echoResult(biService.clients());
    }

    @PostMapping("/cluster/test")
    public String clusterTestAction(@RequestBody Map<?, ?> param) {
        JsonNode content = DPUtil.toJSON(param.get("content"));
        return ApiUtil.echoResult(biService.clusterTest(content));
    }

    @PostMapping("/job/status")
    public String jobStatusAction(@RequestBody Map<?, ?> param) {
        JsonNode content = DPUtil.toJSON(param.get("content"));
        String jobId = DPUtil.parseString(param.get("jobId"));
        return ApiUtil.echoResult(biService.jobStatus(content, jobId));
    }

    @PostMapping("/job/cancel")
    public String jobCancelAction(@RequestBody Map<?, ?> param) {
        JsonNode content = DPUtil.toJSON(param.get("content"));
        String jobId = DPUtil.parseString(param.get("jobId"));
        return ApiUtil.echoResult(biService.jobCancel(content, jobId));
    }

    @PostMapping("/job/log")
    public String jobLogAction(@RequestBody Map<?, ?> param) {
        JsonNode content = DPUtil.toJSON(param.get("content"));
        String jobId = DPUtil.parseString(param.get("jobId"));
        String logType = DPUtil.parseString(param.get("logType"));
        Integer byteLength = DPUtil.parseInt(param.get("byteLength"));
        return ApiUtil.echoResult(biService.jobLog(content, jobId, logType, byteLength));
    }

}
