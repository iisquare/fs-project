package com.iisquare.fs.web.cron.stage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.util.DAGUtil;
import com.iisquare.fs.web.cron.core.Stage;
import java.util.Map;

public class APIConfigStage extends Stage {
    @Override
    public Map<String, Object> call() throws Exception {
        options = DAGUtil.formatOptions(options, config);
        String url = options.at("/url").asText().trim();
        String checkField = options.at("/checkField").asText().trim();
        // 旧版本表单写入 checkmodel，历史节点执行时优先使用该值
        String checkValue = options.at(options.has("checkmodel") ? "/checkmodel" : "/checkValue").asText();
        String dataField = options.at("/dataField").asText().trim();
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
        JsonNode json = DPUtil.parseJSON(response.body);
        if (null == json) {
            return ApiUtil.result(1002, "无法解析JSON响应", "parse response error:" + response.body);
        }
        if (!DPUtil.empty(checkField) && !checkValue.equals(resolve(json, checkField).asText(""))) {
            return ApiUtil.result(1003, "接口校验失败", "response check error:" + json.toPrettyString());
        }
        JsonNode data = resolve(json, dataField);
        if (DPUtil.empty(dataField)) {
            data = json;
        } else if (data.isMissingNode()) {
            return ApiUtil.result(1005, "响应数据字段不存在", "data field not found:" + dataField);
        }
        if (!data.isObject()) {
            return ApiUtil.result(1007, "配置数据必须是JSON对象", "config data must be object:" + data);
        }
        return ApiUtil.result(0, null, data);
    }

    private JsonNode resolve(JsonNode root, String path) {
        if (DPUtil.empty(path)) return root;
        String target = path.trim();
        if (target.startsWith("/")) return root.at(target);
        JsonNode current = root;
        for (String segment : target.split("\\.")) {
            if (null == current || current.isNull() || current.isMissingNode()) return MissingNode.getInstance();
            if (current.isArray()) {
                try {
                    current = current.get(Integer.parseInt(segment));
                } catch (NumberFormatException e) {
                    return MissingNode.getInstance();
                }
            } else {
                current = current.get(segment);
            }
        }
        return null == current ? MissingNode.getInstance() : current;
    }

}
