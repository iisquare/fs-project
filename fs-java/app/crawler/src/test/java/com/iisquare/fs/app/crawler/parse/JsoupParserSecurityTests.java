package com.iisquare.fs.app.crawler.parse;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class JsoupParserSecurityTests {

    private static final String HTML = "<html><head><title>Safe Title</title></head><body>"
        + "<a class=\"item\" href=\"/docs\">Hello</a></body></html>";

    @Test
    public void allowsReadOnlyExtractionPipelines() throws Exception {
        Parser parser = new JsoupParser().load("""
            {
              title: title(),
              text: body().select(".item").text(),
              href: select(".item").attr("href"),
              count: select(".item").size()
            }
            """);

        JsonNode result = parser.parse(HTML);

        assertEquals("Safe Title", result.path("title").asText());
        assertEquals("Hello", result.path("text").asText());
        assertEquals("/docs", result.path("href").asText());
        assertEquals(1, result.path("count").asInt());
    }

    @Test
    public void rejectsReflectionEntryPoints() throws Exception {
        try {
            new JsoupParser().load("""
                {
                  x: getClass().getClassLoader().loadClass("java.lang.String")
                }
                """).parse(HTML);
            fail("expression should have been rejected");
        } catch (Exception e) {
            assertTrue(e.getMessage() != null && e.getMessage().contains("not allowed"));
        }
    }

}
