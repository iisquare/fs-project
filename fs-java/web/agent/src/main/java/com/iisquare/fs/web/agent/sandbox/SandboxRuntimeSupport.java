package com.iisquare.fs.web.agent.sandbox;

import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.core.AgenticRuntime;

import java.util.LinkedHashSet;
import java.util.Set;

public final class SandboxRuntimeSupport {

    private SandboxRuntimeSupport() {
    }

    public static int userId(AgenticRuntime runtime) {
        int uid = DPUtil.parseInt(runtime.system().get("userId"));
        if (uid < 1) throw new IllegalStateException("当前调用没有可用的用户身份");
        return uid;
    }

    public static Set<Integer> roleIds(AgenticRuntime runtime) {
        return new LinkedHashSet<>(DPUtil.parseIntList(
                DPUtil.parseString(runtime.system().get("roleIds"))));
    }

    /**
     * 当前节点是否允许共享技能工具。
     *
     * 共享技能按用户维度稳定挂载；沙箱命令节点即使关闭技能工具，也不能用空技能集合
     * 覆盖用户已有的只读挂载，否则不同节点会来回重建同一用户的 runtime。
     */
    public static boolean skillEnabled(AgenticRuntime runtime) {
        com.fasterxml.jackson.databind.node.ObjectNode data = runtime.currentNodeData();
        return null != data && data.at("/skillEnabled").asBoolean(false);
    }
}
