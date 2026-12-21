package com.iisquare.fs.base.dag.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.dag.core.DAGConfig;
import com.iisquare.fs.base.dag.util.DAGHttpUtil;

public class APIConfigNode extends DAGConfig {
    @Override
    public JsonNode process() throws Exception {
        DAGHttpUtil.Response response = DAGHttpUtil.execute(options);
        return DAGHttpUtil.responseData(options, response);
    }
}
