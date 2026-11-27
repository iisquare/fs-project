package com.iisquare.fs.web.bi.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.service.ExcelFileService;
import org.junit.Assert;
import org.junit.Test;

import java.util.LinkedHashMap;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class DiagramExcelControllerTest {

    @Test
    public void listReturnsRowsAtStandardDataLevel() {
        ExcelFileService service = mock(ExcelFileService.class);
        ObjectNode data = DPUtil.objectNode();
        ObjectNode file = data.putArray("rows").addObject();
        file.put("fileId", "file-1").put("name", "orders.xlsx");
        when(service.list(anyMap())).thenReturn(ApiUtil.result(0, null, data));
        DiagramExcelController controller = new DiagramExcelController();
        controller.excelFileService = service;

        JsonNode result = DPUtil.parseJSON(controller.listAction(new LinkedHashMap<>()));

        Assert.assertEquals(0, result.at("/code").asInt());
        Assert.assertEquals("file-1", result.at("/data/rows/0/fileId").asText());
        Assert.assertTrue(result.at("/data/data").isMissingNode());
    }
}
