package com.iisquare.fs.base.dag;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.util.DAGHttpUtil;
import com.sun.net.httpserver.HttpServer;
import org.junit.Assert;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public class DAGHttpUtilTests {

    @Test
    public void executesConfiguredRequestAndExtractsRecords() throws Exception {
        AtomicReference<String> requestText = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/orders", exchange -> {
            requestText.set(exchange.getRequestMethod() + "|"
                    + exchange.getRequestURI().getRawQuery() + "|"
                    + exchange.getRequestHeaders().getFirst("X-Test") + "|"
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"code\":0,\"data\":{\"rows\":[{\"id\":1},{\"id\":2}]}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            JsonNode options = DPUtil.parseJSON("{" +
                    "\"method\":\"POST\"," +
                    "\"url\":\"http://127.0.0.1:" + server.getAddress().getPort() + "/api/orders#section\"," +
                    "\"params\":{\"token\":\"a b\"},\"headers\":{\"X-Test\":\"ok\"}," +
                    "\"body\":{\"type\":\"json\",\"content\":\"{\\\"name\\\":\\\"alice\\\"}\"}," +
                    "\"checkField\":\"code\",\"checkValue\":\"0\",\"dataField\":\"data.rows\"}");
            DAGHttpUtil.Response response = DAGHttpUtil.execute(options);
            JsonNode data = DAGHttpUtil.responseData(options, response);
            List<JsonNode> records = DAGHttpUtil.records(data);
            Assert.assertEquals(2, records.size());
            Assert.assertEquals(2, records.get(1).at("/id").asInt());
            Assert.assertEquals(
                    "POST|token=a+b|ok|{\"name\":\"alice\"}", requestText.get());
            Assert.assertTrue(response.requestUrl().endsWith("/api/orders?token=a+b"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void resolvesDotAndPointerPaths() {
        JsonNode root = DPUtil.parseJSON("{\"data\":{\"rows\":[{\"id\":1}]}}");
        Assert.assertEquals(1, DAGHttpUtil.resolve(root, "data.rows[0].id").asInt());
        Assert.assertEquals(1, DAGHttpUtil.resolve(root, "/data/rows/0/id").asInt());
        Assert.assertEquals("value",
                DAGHttpUtil.records(DPUtil.parseJSON("\"value\"")).get(0).fieldNames().next());
    }

    @Test
    public void replacesRequestWithJsonPayload() {
        JsonNode options = DPUtil.parseJSON(
                "{\"url\":\"http://example.com\",\"headers\":{\"X-Test\":\"ok\"}," +
                        "\"body\":{\"type\":\"raw\",\"content\":\"old\"}}");
        JsonNode target = DAGHttpUtil.withJsonPayload(options, DPUtil.parseJSON("{\"id\":1}"));
        Assert.assertEquals("json", target.at("/body/type").asText());
        Assert.assertEquals("{\"id\":1}", target.at("/body/content").asText());
        Assert.assertEquals("ok", target.at("/headers/X-Test").asText());
    }

    @Test
    public void encodesFormAndXmlBodies() throws Exception {
        AtomicReference<String> form = new AtomicReference<>();
        AtomicReference<String> xml = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/form", exchange -> {
            form.set(exchange.getRequestHeaders().getFirst("Content-Type") + "|"
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.createContext("/xml", exchange -> {
            xml.set(exchange.getRequestHeaders().getFirst("Content-Type") + "|"
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            DAGHttpUtil.execute(DPUtil.parseJSON("{" +
                    "\"method\":\"POST\",\"url\":\"" + base + "/form\"," +
                    "\"body\":{\"type\":\"x-www-form-urlencoded\",\"form\":{\"name\":\"a b\"}}}"));
            DAGHttpUtil.execute(DPUtil.parseJSON("{" +
                    "\"method\":\"POST\",\"url\":\"" + base + "/xml\"," +
                    "\"body\":{\"type\":\"xml\",\"content\":\"<row><id>1</id></row>\"}}"));
            Assert.assertEquals(
                    "application/x-www-form-urlencoded;charset=UTF-8|name=a+b", form.get());
            Assert.assertEquals(
                    "application/xml;charset=UTF-8|<row><id>1</id></row>", xml.get());
        } finally {
            server.stop(0);
        }
    }
}
