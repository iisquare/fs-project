package com.iisquare.fs.web.agent.sandbox;

import com.iisquare.fs.base.core.util.ApiUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 沙箱关闭时的统一业务响应。 */
public final class SandboxAvailability {

    public static final int UNAVAILABLE_CODE = 9503;
    public static final String UNAVAILABLE_MESSAGE = "沙箱功能暂不可用";

    private SandboxAvailability() {
    }

    public static Map<String, Object> result() {
        return ApiUtil.result(UNAVAILABLE_CODE, UNAVAILABLE_MESSAGE, null);
    }

    public static String echo() {
        return ApiUtil.echoResult(UNAVAILABLE_CODE, UNAVAILABLE_MESSAGE, null);
    }

    /** 二进制下载接口在写文件前发现开关关闭时，也返回同一份 JSON。 */
    public static void write(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(echo());
    }
}
