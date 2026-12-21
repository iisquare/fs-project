package com.iisquare.fs.app.flink.core;

import com.iisquare.fs.app.flink.stream.JDBCSinkNode;
import com.iisquare.fs.app.flink.stream.KafkaSinkNode;
import com.iisquare.fs.app.flink.stream.MySQLCaptureNode;
import com.iisquare.fs.app.flink.stream.WindowTransformNode;
import com.iisquare.fs.app.flink.stream.WindowUnwrapTransformNode;
import com.iisquare.fs.base.dag.core.DAGException;
import com.iisquare.fs.base.dag.core.DAGNode;
import com.iisquare.fs.base.dag.node.JarNode;
import org.junit.Assert;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

public class FlinkContractUtilTests {

    @Test
    public void windowBatchCanGoDirectlyToMessageSink() {
        WindowTransformNode window = new WindowTransformNode();
        KafkaSinkNode kafka = new KafkaSinkNode();
        connect(window, kafka);
        FlinkContractUtil.validate(nodes(window, kafka));
    }

    @Test
    public void windowBatchRequiresExplicitUnwrapBeforeJdbc() {
        WindowTransformNode window = new WindowTransformNode();
        JDBCSinkNode jdbc = new JDBCSinkNode();
        connect(window, jdbc);
        DAGException error = Assert.assertThrows(
                DAGException.class,
                () -> FlinkContractUtil.validate(nodes(window, jdbc)));
        Assert.assertTrue(error.getMessage().contains("窗口批次信封"));
        Assert.assertTrue(error.getMessage().contains("窗口展开"));

        WindowTransformNode validWindow = new WindowTransformNode();
        WindowUnwrapTransformNode unwrap = new WindowUnwrapTransformNode();
        JDBCSinkNode validJdbc = new JDBCSinkNode();
        connect(validWindow, unwrap);
        connect(unwrap, validJdbc);
        FlinkContractUtil.validate(nodes(validWindow, unwrap, validJdbc));
    }

    @Test
    public void unwrapRejectsRawRecordInput() {
        MySQLCaptureNode cdc = new MySQLCaptureNode();
        WindowUnwrapTransformNode unwrap = new WindowUnwrapTransformNode();
        connect(cdc, unwrap);
        DAGException error = Assert.assertThrows(
                DAGException.class,
                () -> FlinkContractUtil.validate(nodes(cdc, unwrap)));
        Assert.assertTrue(error.getMessage().contains("只接受 WindowTransform"));
    }

    @Test
    public void jarIsUnrestrictedAndCanFeedWindowUnwrap() {
        WindowTransformNode window = new WindowTransformNode();
        JarNode jar = new JarNode();
        WindowUnwrapTransformNode unwrap = new WindowUnwrapTransformNode();
        connect(window, jar);
        connect(jar, unwrap);
        FlinkContractUtil.validate(nodes(window, jar, unwrap));
    }

    @Test
    public void sinkCannotConnectToDownstreamNode() {
        MySQLCaptureNode cdc = new MySQLCaptureNode();
        JDBCSinkNode jdbc = new JDBCSinkNode();
        WindowTransformNode window = new WindowTransformNode();
        connect(cdc, jdbc);
        connect(jdbc, window);
        DAGException error = Assert.assertThrows(
                DAGException.class,
                () -> FlinkContractUtil.validate(nodes(cdc, jdbc, window)));
        Assert.assertTrue(error.getMessage().contains("流程终点"));
    }

    private static void connect(DAGNode<?> source, DAGNode<?> target) {
        source.getTargets().add(target);
        target.getSources().add(source);
    }

    private static Map<String, DAGNode<?>> nodes(DAGNode<?>... nodes) {
        Map<String, DAGNode<?>> result = new LinkedHashMap<>();
        for (int index = 0; index < nodes.length; index++) {
            result.put("" + index, nodes[index]);
        }
        return result;
    }
}
