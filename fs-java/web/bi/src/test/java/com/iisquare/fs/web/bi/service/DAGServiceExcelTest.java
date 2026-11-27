package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.junit.Assert;
import org.junit.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class DAGServiceExcelTest {

    @Test
    public void runtimeReplacesExcelPathWithTemporaryUrlFromFileId() {
        ExcelFileService files = mock(ExcelFileService.class);
        DAGService service = new DAGService();
        service.excelFileService = files;
        ObjectNode frame = frame("读取订单", "file-7", "/data/orders.xlsx");
        when(files.temporaryUrl("file-7", 21600000))
                .thenReturn("http://files/orders.xlsx?expire=21600000");

        String error = service.resolveExcelFiles(frame, 21600000);

        Assert.assertNull(error);
        Assert.assertEquals("http://files/orders.xlsx?expire=21600000",
                frame.at("/nodes/0/options/path").asText());
        Assert.assertEquals("file-7", frame.at("/nodes/0/options/fileId").asText());
        verify(files).temporaryUrl("file-7", 21600000);
    }

    @Test
    public void runtimeReportsMissingExcelWithoutChangingManualPath() {
        ExcelFileService files = mock(ExcelFileService.class);
        DAGService service = new DAGService();
        service.excelFileService = files;
        ObjectNode frame = frame("读取订单", "file-7", "/data/orders.xlsx");
        when(files.temporaryUrl("file-7", 21600000)).thenReturn(null);

        String error = service.resolveExcelFiles(frame, 21600000);

        Assert.assertEquals("节点“读取订单”引用的 Excel 文件不存在、已删除或无法生成远程访问链接", error);
        Assert.assertEquals("/data/orders.xlsx", frame.at("/nodes/0/options/path").asText());
    }

    @Test
    public void manualPathRemainsCompatibleWhenFileIdIsEmpty() {
        ExcelFileService files = mock(ExcelFileService.class);
        DAGService service = new DAGService();
        service.excelFileService = files;
        ObjectNode frame = frame("本地文件", "", "hdfs:///data/orders.xlsx");

        String error = service.resolveExcelFiles(frame, 21600000);

        Assert.assertNull(error);
        Assert.assertEquals("hdfs:///data/orders.xlsx", frame.at("/nodes/0/options/path").asText());
    }

    private ObjectNode frame(String name, String fileId, String path) {
        ObjectNode frame = DPUtil.objectNode();
        ArrayNode nodes = frame.putArray("nodes");
        ObjectNode node = nodes.addObject();
        node.put("id", "dag_1_excel").put("type", "ExcelSource").put("name", name);
        ObjectNode options = node.putObject("options");
        options.put("fileId", fileId).put("path", path);
        return frame;
    }
}
