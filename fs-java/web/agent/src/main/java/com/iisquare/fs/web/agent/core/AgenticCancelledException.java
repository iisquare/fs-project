package com.iisquare.fs.web.agent.core;

/** 用户主动停止编排运行。 */
public class AgenticCancelledException extends RuntimeException {

    public AgenticCancelledException() {
        super("生成已停止");
    }
}
