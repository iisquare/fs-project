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

/**
 * 共享技能 function tool。
 *
 * 与 bot 客户端的 local_skill 一样，技能由独立函数管理，不要求模型拼接 shell 命令。
 * list / files / read 用于发现技能和读取说明，invoke 调用技能包 fs-agent.json 声明的入口。
 */
@Service
public class SharedSkillTool implements AgenticTool {

    @Autowired
    SandboxProperties properties;
    @Autowired
    SandboxControlClient client;
    @Autowired
    SandboxSkillCatalog skillCatalog;

    @Override
    public String kind() {
        return "shared_skill";
    }

    @Override
    public ObjectNode definition(JsonNode item) {
        if (!properties.isEnabled()) return null;
        String name = item.at("/name").asText("");
        if (DPUtil.empty(name)) return null;
        ArrayNode params = DPUtil.arrayNode();
        ObjectNode action = AgenticTool.schema("string", "要执行的操作");
        action.putArray("enum").add("list").add("files").add("read").add("invoke");
        params.add(AgenticTool.parameter("action", true, action));
        params.add(AgenticTool.parameter("name", false,
                AgenticTool.schema("string", "技能目录名；files、read、invoke 必填，先用 list 获取")));
        params.add(AgenticTool.parameter("path", false,
                AgenticTool.schema("string", "技能目录内的相对路径；read 省略时读取 SKILL.md")));
        params.add(AgenticTool.parameter("entrypoint", false,
                AgenticTool.schema("string", "技能入口名称；invoke 省略时为 run")));
        ObjectNode argSchema = AgenticTool.schema("object", "调用技能入口时的字符串参数");
        argSchema.putObject("additionalProperties").put("type", "string");
        params.add(AgenticTool.parameter("args", false, argSchema));
        params.add(AgenticTool.parameter("timeoutSeconds", false,
                AgenticTool.schema("integer", "invoke 超时秒数，默认 60，最大 600")));
        return AgenticTool.definition(name, params, item);
    }

    @Override
    public Object invoke(AgenticRuntime runtime, JsonNode item, Map<String, Object> args,
                         Map<String, ObjectNode> outputs, Map<String, Object> variables) {
        if (!properties.isEnabled()) return SandboxAvailability.result();
        int uid = SandboxRuntimeSupport.userId(runtime);
        client.ensure(uid, skillCatalog.mountable(SandboxRuntimeSupport.roleIds(runtime)));
        String action = DPUtil.trim(DPUtil.parseString(args.get("action")));
        if (DPUtil.empty(action)) throw new IllegalArgumentException("shared_skill 需要 action");
        if ("list".equals(action)) return client.listSkills(uid);
        String name = DPUtil.trim(DPUtil.parseString(args.get("name")));
        if (DPUtil.empty(name)) throw new IllegalArgumentException(action + " 需要技能 name，可先调用 action=list");
        ObjectNode request = DPUtil.objectNode();
        request.put("name", name);
        if ("files".equals(action)) return client.skillFiles(uid, request);
        if ("read".equals(action)) {
            request.put("path", DPUtil.parseString(args.get("path")));
            return client.readSkill(uid, request);
        }
        if ("invoke".equals(action)) {
            request.put("entrypoint", DPUtil.parseString(args.get("entrypoint")));
            int timeout = DPUtil.parseInt(args.get("timeoutSeconds"));
            if (timeout <= 0) timeout = 60;
            request.put("timeoutSeconds", Math.max(1, Math.min(600, timeout)));
            ObjectNode values = request.putObject("args");
            Object raw = args.get("args");
            if (raw instanceof Map<?, ?> source) {
                for (Map.Entry<?, ?> entry : source.entrySet()) {
                    values.put(DPUtil.parseString(entry.getKey()), DPUtil.parseString(entry.getValue()));
                }
            }
            return client.invokeSkill(uid, request);
        }
        throw new IllegalArgumentException("不支持的 shared_skill action：" + action);
    }

}
