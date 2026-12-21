package com.iisquare.fs.web.spider.parser;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class JsoupParserSecurityTests {

    private static final String HTML = "<html><head><title>Safe Title</title></head><body>"
        + "<a id=\"item\" class=\"item\" href=\"/docs\"><strong>Hello</strong></a>"
        + "<span class=\"item\">World</span></body></html>";

    @Test
    public void allowsReadOnlyExtractionPipelines() throws Exception {
        Parser parser = new JsoupParser().load("""
            {
              title: title(),
              bodyText: body().text(),
              itemText: body().select("#item").text(),
              itemHtml: select("#item").html(),
              itemHref: select("#item").attr("href"),
              itemCount: select(".item").size(),
              itemIsMatch: select("#item").is("#item"),
              firstItem: select(".item").eq(0).text()
            }
            """);

        JsonNode result = parser.parse(HTML, "https://example.test/");

        assertEquals("Safe Title", result.path("title").asText());
        assertEquals("HelloWorld", result.path("bodyText").asText());
        assertEquals("Hello", result.path("itemText").asText());
        assertEquals("<strong>Hello</strong>", result.path("itemHtml").asText());
        assertEquals("/docs", result.path("itemHref").asText());
        assertEquals(2, result.path("itemCount").asInt());
        assertTrue(result.path("itemIsMatch").asBoolean());
        assertEquals("Hello", result.path("firstItem").asText());
    }

    @Test
    public void preservesNestedAndArrayExtraction() throws Exception {
        Parser parser = new JsoupParser().load("""
            {
              title: title(),
              verify: body().select("#item").size(),
              -: body() {
                list: select(".item") [
                  text: text(),
                  href: attr("href"),
                  absoluteHref: attr("abs:href"),
                  markup: html()
                ]
              }
            }
            """);

        JsonNode result = parser.parse(HTML, "https://example.test/");

        assertEquals("Safe Title", result.path("title").asText());
        assertEquals(1, result.path("verify").asInt());
        assertEquals(2, result.path("list").size());
        assertEquals("Hello", result.path("list").path(0).path("text").asText());
        assertEquals("/docs", result.path("list").path(0).path("href").asText());
        assertEquals("https://example.test/docs", result.path("list").path(0).path("absoluteHref").asText());
        assertEquals("<strong>Hello</strong>", result.path("list").path(0).path("markup").asText());
        assertEquals("World", result.path("list").path(1).path("text").asText());
    }

    @Test
    public void rejectsReflectionEntryPoints() throws Exception {
        assertRejected("""
            {
              x: getClass().getClassLoader().loadClass("java.lang.String")
            }
            """);
    }

    @Test
    public void rejectsMutatingJsoupMethods() throws Exception {
        assertRejected("""
            {
              x: empty()
            }
            """);
    }

    @Test
    public void rejectsPipelineAfterScalarResult() throws Exception {
        assertRejected("""
            {
              x: title().trim()
            }
            """);
    }

    @Test
    public void enforcesMethodReceiverTypes() throws Exception {
        assertRejected("""
            {
              x: body().title()
            }
            """);
    }

    @Test
    public void limitsPipelineDepth() throws Exception {
        StringBuilder expression = new StringBuilder("{ x: body()");
        for (int i = 0; i < 40; i++) expression.append(".select(\"body\")");
        expression.append(" }");

        Exception error = assertRejected(expression.toString());
        assertTrue(error.getMessage().contains("maximum depth"));
    }

    private Exception assertRejected(String expression) throws Exception {
        try {
            new JsoupParser().load(expression).parse(HTML, "https://example.test/");
            fail("expression should have been rejected");
            return null;
        } catch (Exception e) {
            assertTrue("unexpected error: " + e.getMessage(), e.getMessage() != null);
            return e;
        }
    }

}
