package com.iisquare.fs.web.bi.util;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.web.util.RpcUtil;
import feign.Request;
import feign.Response;
import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

public class RpcUtilTest {

    @Test
    public void httpFailureIncludesStatusAndBody() {
        String body = "{\"status\":500,\"error\":\"Internal Server Error\"}";
        Response response = response(500, body);

        Map<String, Object> result = RpcUtil.result(response);

        Assert.assertEquals(100500, ApiUtil.code(result));
        Assert.assertEquals("上游服务调用失败（HTTP 500）", ApiUtil.message(result));
        Assert.assertEquals(body, ApiUtil.data(result, String.class));
    }

    @Test
    public void standardBusinessResponseRemainsUnchanged() {
        Map<String, Object> result = RpcUtil.result(response(
                200, "{\"code\":2002,\"message\":\"集群连接失败\",\"data\":null}"));

        Assert.assertEquals(2002, ApiUtil.code(result));
        Assert.assertEquals("集群连接失败", ApiUtil.message(result));
    }

    private Response response(int status, String body) {
        Request request = Request.create(
                Request.HttpMethod.POST,
                "http://127.0.0.1/bi/cluster/test",
                Map.of(),
                null,
                StandardCharsets.UTF_8
        );
        return Response.builder()
                .status(status)
                .headers(Map.of())
                .request(request)
                .body(body, StandardCharsets.UTF_8)
                .build();
    }
}
