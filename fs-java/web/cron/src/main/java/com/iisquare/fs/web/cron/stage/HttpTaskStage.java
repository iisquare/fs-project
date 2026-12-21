package com.iisquare.fs.web.cron.stage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.util.DAGUtil;
import com.iisquare.fs.web.cron.core.Stage;

import java.util.Map;

/**
 * HTTP 基础任务：执行一次接口请求，并将状态码、响应头和响应体写入任务日志。
 */
public class HttpTaskStage extends Stage {
    @Override
    public Map<String, Object> call() throws Exception {
        options = DAGUtil.formatOptions(options, config);
        String url = options.at("/url").asText().trim();
        if (DPUtil.empty(url)) {
            return ApiUtil.result(1001, "接口地址不能为空", "url empty:" + options.toPrettyString());
        }
        HttpRequestSupport.Response response;
        try {
            response = HttpRequestSupport.execute(options);
        } catch (Exception e) {
            return ApiUtil.result(1004, "请求接口失败", e.getClass().getSimpleName() + ":" + e.getMessage());
        }
        if (response.status < 200 || response.status >= 400) {
            return ApiUtil.result(1002, "接口响应状态异常", "HTTP " + response.status + ":" + response.body);
        }
        ObjectNode result = DPUtil.objectNode();
        result.put("statusCode", response.status);
        result.set("headers", DPUtil.toJSON(response.headers));
        result.put("body", response.body);
        JsonNode json = DPUtil.parseJSON(response.body);
        if (null != json) result.set("json", json);
        return ApiUtil.result(0, null, result);
    }
}
