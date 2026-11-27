package com.iisquare.fs.web.flink.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FlinkClusterClientTests {

    private HttpServer server;
    private String rest;

    @Before
    public void startServer() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        rest = "http://127.0.0.1:" + server.getAddress().getPort();
        respond("/jobs/job123", """
                {"vertices":[{"id":"vertex1","name":"source"}]}
                """);
        respond("/jobs/job123/vertices/vertex1", """
                {"subtasks":[{"subtask":0,"taskmanager-id":"tm1"}]}
                """);
        respond("/jobmanager/log", "jobmanager-line\n");
        respond("/jobmanager/stdout", "jobmanager-console\n");
        respond("/taskmanagers/tm1/log", "taskmanager-line\n");
        respond("/taskmanagers/tm1/stdout", "taskmanager-console\n");
        server.start();
    }

    @After
    public void stopServer() {
        if (null != server) server.stop(0);
    }

    @Test
    public void readJobLogsFromJobManagerAndTaskManager() {
        ObjectNode content = DPUtil.objectNode();
        content.put("rest", rest);
        content.put("webUi", "http://ui.example/");
        Map<String, Object> result = FlinkClusterClient.jobLog(
                content, "job123", "all", 102400);
        assertTrue(ApiUtil.succeed(result));
        JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
        String logs = data.path("content").asText();
        assertTrue(logs.contains("jobmanager-line"));
        assertTrue(logs.contains("taskmanager-line"));
        assertEquals(1, data.path("taskmanagers").size());
        assertEquals("http://ui.example/#/job/running/job123/overview",
                data.path("runningJobUrl").asText());
        assertEquals("http://ui.example/#/task-manager/tm1/logs",
                data.path("logPageUrl").asText());
    }

    @Test
    public void readTaskManagerLogsAndReturnMatchingPage() {
        ObjectNode content = DPUtil.objectNode();
        content.put("rest", rest);
        content.put("webUi", "http://ui.example");
        Map<String, Object> result = FlinkClusterClient.jobLog(
                content, "job123", "taskmanager", 102400);
        assertTrue(ApiUtil.succeed(result));
        JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
        String logs = data.path("content").asText();
        assertTrue(logs.contains("taskmanager-line"));
        assertTrue(!logs.contains("jobmanager-line"));
        assertEquals("http://ui.example/#/task-manager/tm1/logs",
                data.path("logPageUrl").asText());
    }

    @Test
    public void readConsoleOutputsFromJobManagerAndTaskManager() {
        ObjectNode content = DPUtil.objectNode();
        content.put("rest", rest);
        content.put("webUi", "http://ui.example");
        Map<String, Object> result = FlinkClusterClient.jobLog(
                content, "job123", "stdout", 102400);
        assertTrue(ApiUtil.succeed(result));
        JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
        String outputs = data.path("content").asText();
        assertTrue(outputs.contains("jobmanager-console"));
        assertTrue(outputs.contains("taskmanager-console"));
        assertTrue(!outputs.contains("taskmanager-line"));
        assertEquals("http://ui.example/#/task-manager/tm1/stdout",
                data.path("logPageUrl").asText());
        assertEquals("http://ui.example/#/task-manager/tm1/stdout",
                data.path("taskmanagers").get(0).path("url").asText());
    }

    private void respond(String path, String body) {
        server.createContext(path, exchange -> write(exchange, body));
    }

    private void write(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

}
