package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.bi.dao.DiagramDao;
import com.iisquare.fs.web.bi.entity.Diagram;
import org.junit.Assert;
import org.junit.Test;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class DAGServiceDiagramConfigTest {

    @Test
    public void exposesCheckpointOptionsWithoutSourceSpecificCommitPolicy() {
        DiagramDao dao = mock(DiagramDao.class);
        DAGService service = new DAGService();
        service.diagramDao = dao;
        Diagram diagram = Diagram.builder()
                .id(1).name("订单流").engine("flink").model("stream")
                .status(1).content("{\"cells\":[]}")
                .checkpointPath("")
                .checkpointMode("AT_LEAST_ONCE")
                .checkpointInterval(60000)
                .checkpointMinPause(500)
                .checkpointMaxConcurrent(4)
                .checkpointIntervalDuringBacklog(30000)
                .build();
        when(dao.findById(1)).thenReturn(Optional.of(diagram));

        ObjectNode frame = service.diagram(1, DPUtil.objectNode());

        Assert.assertFalse(frame.has("offsetCommit"));
        Assert.assertFalse(frame.at("/checkpoint/enabled").asBoolean());
        Assert.assertEquals(600000, frame.at("/checkpoint/timeout").asInt());
        Assert.assertEquals("AT_LEAST_ONCE", frame.at("/checkpoint/mode").asText());
        Assert.assertEquals(1, frame.at("/checkpoint/maxConcurrent").asInt());
        Assert.assertEquals(60000, frame.at("/checkpoint/intervalDuringBacklog").asInt());
    }

    @Test
    public void explicitCheckpointCanEnableTemporaryStorageWithoutOffsetCommit() {
        DiagramDao dao = mock(DiagramDao.class);
        DAGService service = new DAGService();
        service.diagramDao = dao;
        Diagram diagram = Diagram.builder()
                .id(2).name("CDC任务").engine("flink").model("stream")
                .status(1).content("{\"cells\":[]}")
                .checkpointEnabled(1).checkpointPath("")
                .build();
        when(dao.findById(2)).thenReturn(Optional.of(diagram));

        ObjectNode frame = service.diagram(2, DPUtil.objectNode());

        Assert.assertTrue(frame.at("/checkpoint/enabled").asBoolean());
        Assert.assertTrue(frame.at("/checkpoint/explicitEnabled").asBoolean());
    }

    @Test
    public void checkpointDirectoryDoesNotOverrideExplicitDisabledState() {
        DiagramDao dao = mock(DiagramDao.class);
        DAGService service = new DAGService();
        service.diagramDao = dao;
        Diagram diagram = Diagram.builder()
                .id(3).name("暂停CDC任务").engine("flink").model("stream")
                .status(1).content("{\"cells\":[]}")
                .checkpointEnabled(0)
                .checkpointPath("hdfs:///fs-bi/checkpoints")
                .build();
        when(dao.findById(3)).thenReturn(Optional.of(diagram));

        ObjectNode frame = service.diagram(3, DPUtil.objectNode());

        Assert.assertFalse(frame.at("/checkpoint/enabled").asBoolean());
        Assert.assertEquals("hdfs:///fs-bi/checkpoints",
                frame.at("/checkpoint/path").asText());
    }

}
