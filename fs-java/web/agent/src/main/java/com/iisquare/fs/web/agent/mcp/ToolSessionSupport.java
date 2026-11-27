package com.iisquare.fs.web.agent.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.core.AgentGatewayAuth;
import com.iisquare.fs.web.agent.service.AgentApiKeyService;
import com.iisquare.fs.web.core.mvc.FeignInterceptor;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 工具调用的共用鉴权与上下文入口。
 *
 * - MCP 工具方法（webSearch / webFetch / multimodalAnalyze）调用 {@link #execute(Function)}：
 *   优先校验 Agent API Key；未带 API Key 时继续兼容登录会话（Cookie / Authorization / x-auth-token）。
 *   携带 API Key 又携带有效用户会话时，以会话用户为生效用户，与 /agentic/invoke 同一口径；
 * - 调用任意工具服务（MCP / OpenAPI）时由 {@link #headers(Map, boolean, HttpServletRequest)} 统一处理：
 *   开关为 true 才补 {@code x-auth-token}，为 false 绝不主动添加；
 *   开关 false 时仍会剔除误填进认证 header 的当前调用方会话值，避免泄露。
 */
@Component
public class ToolSessionSupport {

    private static final Logger logger = LoggerFactory.getLogger(ToolSessionSupport.class);
    private static final Pattern TRACE_ID_PATTERN = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final String HEADER_API_KEY = "x-api-key";
    private static final String HEADER_TRACE_ID = "x-trace-id";

    @Autowired
    DefaultRbacService rbacService;
    @Autowired
    AgentApiKeyService agentApiKeyService;
    @Autowired
    AgentGatewayAuth gatewayAuth;

    /**
     * 当前 MCP 工具调用的生效身份。
     *
     * @param uid            最终生效用户
     * @param session        需要传给 LM 的成员会话；纯 API Key 调用且未代理用户时为空
     * @param apiKeyId       Agent API Key 标识；登录会话直调时为 0
     * @param callerType     session / api_key / user_proxy
     * @param userProxy      是否使用请求中的用户会话代理 API Key 用户
     * @param traceId        贯穿本次 MCP 工具与 LM 调用的追踪标识
     */
    public record Invocation(int uid, String session, int apiKeyId, String callerType,
                             boolean userProxy, String traceId) {
    }

    /** 在鉴权与 trace 上下文中执行一次 MCP 工具，不额外记录 MCP 调用日志。 */
    public String execute(Function<Invocation, String> action) {
        HttpServletRequest request = currentRequest();
        String traceId = traceId(request);
        AgentGatewayAuth.Context previous = null;
        boolean gatewayContextChanged = false;
        try {
            Invocation invocation = authenticate(request, traceId);
            previous = gatewayAuth.get();
            gatewayAuth.set(new AgentGatewayAuth.Context(invocation.session(), invocation.traceId()));
            gatewayContextChanged = true;
            return action.apply(invocation);
        } finally {
            if (gatewayContextChanged) gatewayAuth.set(previous);
        }
    }

    /**
     * 兼容只取登录会话的调用方。新工具方法应使用 execute，以完成统一鉴权并设置 trace 上下文。
     */
    public String requireSession() {
        HttpServletRequest request = currentRequest();
        if (null == request) {
            throw new IllegalStateException("MCP 工具认证失败（未获取到当前请求）");
        }
        return authenticate(request, traceId(request)).session();
    }

    protected Invocation authenticate(HttpServletRequest request, String traceId) {
        if (null == request) {
            throw new IllegalStateException("MCP 工具认证失败（未获取到当前请求）");
        }
        String apiKey = DPUtil.trim(DPUtil.parseString(request.getHeader(HEADER_API_KEY)));
        if (!DPUtil.empty(apiKey)) {
            AgentApiKeyService.AuthenticatedKey auth;
            try {
                auth = agentApiKeyService.authenticate(apiKey, request);
            } catch (Exception e) {
                logger.warn("MCP Agent API Key validation failed", e);
                throw new IllegalStateException("MCP 工具认证暂不可用，请稍后重试");
            }
            if (null == auth) {
                throw new IllegalStateException(
                        "MCP 工具认证失败：Agent API Key 无效、已过期或所属用户不可用");
            }
            return new Invocation(auth.uid(), auth.session(), auth.key().getId(),
                    auth.userProxy() ? "user_proxy" : "api_key", auth.userProxy(), traceId);
        }
        String token;
        try {
            token = rbacService.token(request);
        } catch (Exception e) {
            logger.warn("MCP session resolve failed", e);
            throw new IllegalStateException("MCP 工具登录会话校验暂不可用，请稍后重试");
        }
        if (DPUtil.empty(token)) {
            throw new IllegalStateException(
                    "MCP 工具认证失败：请提供 x-api-key，或登录会话"
                            + "（Cookie、Authorization: Bearer、x-auth-token）");
        }
        JsonNode identity;
        try {
            identity = rbacService.identityByToken(token);
        } catch (Exception e) {
            // 校验失败的内部原因只留在服务端日志，不把 Feign / 地址等细节回给模型
            logger.warn("MCP session validation failed", e);
            throw new IllegalStateException("MCP 工具登录会话校验暂不可用，请稍后重试");
        }
        if (null == identity || identity.isEmpty()) {
            throw new IllegalStateException("MCP 工具登录会话无效或已过期");
        }
        int uid = identity.at("/id").asInt(0);
        return new Invocation(uid, token, 0, "session", false, traceId);
    }

    /** 实际发送给 MCP 服务的请求头：是否补会话完全由工具配置开关决定 */
    public Map<String, String> headers(Map<String, String> configured, boolean passSession) {
        return headers(configured, passSession, currentRequest());
    }

    public Map<String, String> headers(Map<String, String> configured, boolean passSession,
                                       HttpServletRequest request) {
        if (null == request) request = currentRequest();
        Map<String, String> headers = null == configured
                ? new LinkedHashMap<>() : new LinkedHashMap<>(configured);
        // passSession 关闭且没有需要清理的认证头时，不必为取 token 额外调用鉴权服务
        String token = passSession || headers.keySet().stream().anyMatch(this::sessionHeader)
                ? rbacService.token(request) : "";
        if (passSession) {
            // 以调用方会话为准：先移除配置里大小写不同的同名头，避免重复或旧值抢先
            headers.keySet().removeIf(name -> FeignInterceptor.HEADER_AUTH_TOKEN.equalsIgnoreCase(name));
            if (!DPUtil.empty(token)) headers.put(FeignInterceptor.HEADER_AUTH_TOKEN, token);
            return headers;
        }
        // 开关关闭时绝不主动传会话；同时剔除误填进认证 header 的当前调用方会话值
        if (!DPUtil.empty(token)) {
            headers.entrySet().removeIf(entry -> sessionHeader(entry.getKey())
                    && null != entry.getValue() && entry.getValue().contains(token));
        }
        return headers;
    }

    protected boolean sessionHeader(String name) {
        if (null == name) return false;
        return "authorization".equalsIgnoreCase(name)
                || FeignInterceptor.HEADER_AUTH_TOKEN.equalsIgnoreCase(name)
                || "cookie".equalsIgnoreCase(name);
    }

    protected HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes
                ? ((ServletRequestAttributes) attributes).getRequest() : null;
    }

    protected String traceId(HttpServletRequest request) {
        String value = DPUtil.trim(null == request ? "" : DPUtil.parseString(request.getHeader(HEADER_TRACE_ID)));
        if (TRACE_ID_PATTERN.matcher(value).matches()) return value;
        return "mcp-" + UUID.randomUUID().toString().replace("-", "");
    }

}
