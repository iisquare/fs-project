package com.iisquare.fs.web.agent.react;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.core.AgenticRuntime;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxControlClient;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.sandbox.SandboxRuntimeSupport;
import com.iisquare.fs.web.agent.sandbox.SandboxSkillCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class SandboxExecTool implements AgenticTool {

    @Autowired
    SandboxProperties properties;
    @Autowired
    SandboxControlClient client;
    @Autowired
    SandboxSkillCatalog skillCatalog;

    @Override
    public String kind() {
        return "sandbox";
    }

    @Override
    public ObjectNode definition(JsonNode item) {
        if (!properties.isEnabled()) return null;
        String name = item.at("/name").asText("");
        if (DPUtil.empty(name)) return null;
        ArrayNode params = DPUtil.arrayNode();
        params.add(AgenticTool.parameter("command", true,
                AgenticTool.schema("string", "要在用户沙箱工作区执行的 shell 命令")));
        params.add(AgenticTool.parameter("cwd", false,
                AgenticTool.schema("string", "工作目录，默认 /workspace")));
        params.add(AgenticTool.parameter("timeoutSeconds", false,
                AgenticTool.schema("integer", "超时秒数，默认 60，最大 600")));
        return AgenticTool.definition(name, params, item);
    }

    @Override
    public Object invoke(AgenticRuntime runtime, JsonNode item, Map<String, Object> args,
                         Map<String, ObjectNode> outputs, Map<String, Object> variables) {
        if (!properties.isEnabled()) return SandboxAvailability.result();
        int uid = SandboxRuntimeSupport.userId(runtime);
        // 关闭共享技能工具时只确保工作区存在，不能以空技能集合覆盖用户已有的共享挂载。
        if (SandboxRuntimeSupport.skillEnabled(runtime)) {
            client.ensure(uid, skillCatalog.mountable(SandboxRuntimeSupport.roleIds(runtime)));
        } else {
            client.ensureWorkspace(uid);
        }
        ObjectNode request = DPUtil.objectNode();
        request.put("command", DPUtil.parseString(args.get("command")));
        request.put("cwd", DPUtil.parseString(args.get("cwd")));
        int timeout = DPUtil.parseInt(args.get("timeoutSeconds"));
        if (timeout <= 0) timeout = 60;
        request.put("timeoutSeconds", Math.max(1, Math.min(600, timeout)));
        return client.exec(uid, request);
    }
}
