package com.iisquare.fs.app.flink.core;

import com.iisquare.fs.base.dag.core.DAGConfig;
import com.iisquare.fs.base.dag.core.DAGException;
import com.iisquare.fs.base.dag.core.DAGNode;

import java.util.Map;

/**
 * Flink 编排的逻辑数据形态校验。
 *
 * Java 类型层面很多流都是 DataStream<String> 或 DataStream<Object>，无法区分
 * “业务明细”和“窗口批次信封”。这里按节点契约在构图阶段明确区分，避免把批次
 * 信封误当成单行业务记录继续处理。
 */
public final class FlinkContractUtil {

    private enum Shape {
        ANY("任意消息或记录"),
        RECORD("业务明细记录"),
        WINDOW_BATCH("窗口批次信封"),
        NONE("无输出");

        private final String label;

        Shape(String label) {
            this.label = label;
        }
    }

    private FlinkContractUtil() {
    }

    public static void validate(Map<String, DAGNode<?>> nodes) {
        for (DAGNode<?> target : nodes.values()) {
            if (target instanceof DAGConfig || target.getType().endsWith("Config")) continue;
            for (DAGNode<?> source : target.getSources()) {
                if (source instanceof DAGConfig || source.getType().endsWith("Config")) continue;
                Shape output = output(source.getType());
                Shape input = input(target.getType());
                if (compatible(output, input)) continue;
                throw new DAGException(target, message(source, target, output, input));
            }
        }
    }

    static String message(
            DAGNode<?> source, DAGNode<?> target, Shape output, Shape input) {
        String base = "输入格式不兼容：上游 " + source.getName() + "(" + source.getType()
                + ") 输出“" + output.label + "”，当前节点 " + target.getName() + "("
                + target.getType() + ") 需要“" + input.label + "”。";
        if (output == Shape.NONE) {
            return base + "写入节点是流程终点，不能继续连接下游节点。";
        }
        if (output == Shape.WINDOW_BATCH) {
            return base
                    + "可先连接“窗口展开”节点再进入普通处理或写入；"
                    + "若下游需要直接接收整个窗口，可改接 KafkaSink 或控制台。";
        }
        if (input == Shape.WINDOW_BATCH) {
            return base + "“窗口展开”只接受 WindowTransform 输出的窗口批次信封。";
        }
        return base + "请检查上游节点类型，或增加显式转换节点后再连接。";
    }

    static Shape output(String type) {
        if ("WindowTransform".equals(type)) return Shape.WINDOW_BATCH;
        if ("Jar".equals(type)) return Shape.ANY;
        if (type.endsWith("Sink")) return Shape.NONE;
        if (type.endsWith("Source") || type.endsWith("Capture")) return Shape.RECORD;
        return Shape.RECORD;
    }

    static Shape input(String type) {
        if ("Jar".equals(type)) return Shape.ANY;
        if ("WindowUnwrapTransform".equals(type)) return Shape.WINDOW_BATCH;
        if ("KafkaSink".equals(type) || "ConsoleSink".equals(type)) return Shape.ANY;
        if (type.endsWith("Sink")) return Shape.RECORD;
        if (type.endsWith("Source") || type.endsWith("Capture")) return Shape.NONE;
        return Shape.RECORD;
    }

    static boolean compatible(Shape output, Shape input) {
        if (output == Shape.NONE) return false;
        if (input == Shape.NONE) return false;
        if (input == Shape.ANY || output == Shape.ANY) return true;
        return output == input;
    }
}
