package com.iisquare.fs.web.bi.service;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.web.core.rpc.FileRpc;
import feign.Request;
import feign.Response;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ExcelFileServiceListTest {

    @Test
    public void keywordIsMappedToArchiveNameFilter() throws Exception {
        FileRpc rpc = mock(FileRpc.class);
        when(rpc.post(eq("/archive/list"), anyMap())).thenReturn(response(
                "{\"code\":0,\"data\":{\"page\":1,\"pageSize\":30,\"total\":0,\"rows\":[]}}"));
        ExcelFileService service = new ExcelFileService();
        service.fileRpc = rpc;
        service.bucket = "fs-bi";
        service.traceIdentity = "fs-bi-excel";
        Map<String, Object> param = new LinkedHashMap<>();
        param.put("keyword", " test ");

        Map<String, Object> result = service.list(param);

        Assert.assertEquals(0, ApiUtil.code(result));
        ArgumentCaptor<Map<String, Object>> query = ArgumentCaptor.forClass(Map.class);
        verify(rpc).post(eq("/archive/list"), query.capture());
        Assert.assertEquals("test", query.getValue().get("name"));
        Assert.assertFalse(query.getValue().containsKey("keyword"));
        Assert.assertEquals("fs-bi", query.getValue().get("bucket"));
        Assert.assertEquals("fs-bi-excel", query.getValue().get("traceIdentity"));
    }

    private Response response(String json) {
        Request request = Request.create(Request.HttpMethod.POST,
                "http://127.0.0.1/file", Map.of(), null, StandardCharsets.UTF_8);
        return Response.builder()
                .status(200)
                .reason("OK")
                .headers(Map.of())
                .request(request)
                .body(json, StandardCharsets.UTF_8)
                .build();
    }
}
