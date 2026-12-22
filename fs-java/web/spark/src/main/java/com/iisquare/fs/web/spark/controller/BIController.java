package com.iisquare.fs.web.spark.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import com.iisquare.fs.web.core.rbac.PermitRpc;
import com.iisquare.fs.web.spark.service.BIService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    @PostMapping("/dataset")
    public String datasetAction(@RequestBody Map<?, ?> param) {
        JsonNode options = DPUtil.toJSON(param);
        return ApiUtil.echoResult(biService.dataset(options));
    }

    @PostMapping("/matrix")
    public String matrixAction(@RequestBody Map<?, ?> param) {
        JsonNode options = DPUtil.toJSON(param);
        JsonNode dataset = options.at("/dataset");
        JsonNode preview = options.at("/preview");
        return ApiUtil.echoResult(biService.matrix(dataset, preview));
    }

    @PostMapping("/visualize")
    public String visualizeAction(@RequestBody Map<?, ?> param) {
        JsonNode options = DPUtil.toJSON(param);
        JsonNode dataset = options.at("/dataset");
        JsonNode preview = options.at("/preview");
        JsonNode level = options.at("/level");
        return ApiUtil.echoResult(biService.visualize(dataset, preview, level));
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

    /**
     * 仅允许 BI 服务通过签名 RPC 调用，不直接暴露为前端接口。
     */
    @PostMapping("/runtime/restart")
    @PermitRpc
    public String restartRuntimeAction() {
        return ApiUtil.echoResult(biService.restartLocalRuntime());
    }

}
