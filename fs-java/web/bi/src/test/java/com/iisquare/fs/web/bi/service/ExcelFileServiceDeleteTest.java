package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.web.core.rpc.FileRpc;
import feign.Request;
import feign.Response;
import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ExcelFileServiceDeleteTest {

    @Test
    public void deleteRemovesOwnedBiExcelFromFileService() throws Exception {
        FileRpc rpc = mock(FileRpc.class);
        when(rpc.post(eq("/archive/info"), anyMap())).thenReturn(response(
                "{\"code\":0,\"data\":{\"id\":\"file-1\",\"bucket\":\"fs-bi\","
                        + "\"filepath\":\"excel/file-1.xlsx\",\"traceIdentity\":\"fs-bi-excel\","
                        + "\"status\":1,\"deletedTime\":0}}"));
        when(rpc.post(eq("/file/delete"), any(ArrayNode.class))).thenReturn(response(
                "{\"code\":0,\"data\":{\"total\":1,\"deleted\":1}}"));
        ExcelFileService service = new ExcelFileService();
        service.fileRpc = rpc;
        service.bucket = "fs-bi";
        service.traceIdentity = "fs-bi-excel";

        Map<String, Object> result = service.delete("file-1");

        Assert.assertEquals(0, ApiUtil.code(result));
        verify(rpc).post(eq("/file/delete"), any(ArrayNode.class));
    }

    @Test
    public void deleteRejectsFilesOutsideBiExcelCatalog() throws Exception {
        FileRpc rpc = mock(FileRpc.class);
        when(rpc.post(eq("/archive/info"), anyMap())).thenReturn(response(
                "{\"code\":0,\"data\":{\"id\":\"file-1\",\"bucket\":\"other\","
                        + "\"filepath\":\"other/file.xlsx\",\"traceIdentity\":\"other\","
                        + "\"status\":1,\"deletedTime\":0}}"));
        ExcelFileService service = new ExcelFileService();
        service.fileRpc = rpc;
        service.bucket = "fs-bi";
        service.traceIdentity = "fs-bi-excel";

        Map<String, Object> result = service.delete("file-1");

        Assert.assertEquals(1004, ApiUtil.code(result));
    }

    private Response response(String json) throws Exception {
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
