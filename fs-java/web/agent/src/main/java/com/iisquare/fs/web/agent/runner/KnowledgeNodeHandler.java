package com.iisquare.fs.web.agent.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.HttpUtil;
import com.iisquare.fs.web.agent.entity.Tool;
import com.iisquare.fs.web.agent.entity.ToolMethod;
import com.iisquare.fs.web.agent.core.AgenticNodeContext;
import com.iisquare.fs.web.agent.core.AgenticNodeHandler;
import com.iisquare.fs.web.agent.core.AgenticRuntime;
import com.iisquare.fs.web.agent.tool.DocumentParser;
import com.hubspot.jinjava.Jinjava;
import com.iisquare.fs.web.core.rpc.FileRpc;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.iisquare.fs.web.agent.service.KnowledgeService;

/**
 * 知识检索（节点类型：Knowledge）
 */
@Service
public class KnowledgeNodeHandler implements AgenticNodeHandler {

    @Autowired
    com.iisquare.fs.web.agent.react.KnowledgeTool knowledgeTool;

    @Override
    public String type() {
        return "Knowledge";
    }

    @Override
    public ObjectNode execute(AgenticNodeContext ctx) throws Exception {
        ObjectNode data = ctx.data();
        return knowledge(ctx, data);
    }

    protected ObjectNode knowledge(AgenticNodeContext ctx, ObjectNode data) {
        String query = ctx.text(data.at("/query").asText(""));
        ArrayNode list = DPUtil.arrayNode();
        ArrayNode documents = DPUtil.arrayNode();
        List<String> texts = new ArrayList<>();
        for (JsonNode item : data.at("/knowledgeIds")) {
            ctx.runtime().checkCancelled();
            int id = item.asInt(0);
            if (id < 1) continue;
            // 与「知识库工具」共用同一套召回解析：按 recallScope 从 chunks / segments 取结果
            ObjectNode recalled = knowledgeTool.search(id, query);
            recalled.at("/result").forEach(list::add);
            recalled.at("/documents").forEach(documents::add);
            String value = recalled.at("/text").asText("");
            if (!DPUtil.empty(value)) texts.add(value);
        }
        ObjectNode result = DPUtil.objectNode();
        result.set("result", list);
        result.put("text", DPUtil.implode("\n\n", texts));
        if (!documents.isEmpty()) result.set("documents", documents);
        return result;
    }

}
