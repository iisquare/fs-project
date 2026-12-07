package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.base.core.util.DPUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.Assert;
import org.junit.Test;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SandboxAvailabilityTest {

    @Test
    public void unavailableResponseUsesSharedCodeAndMessage() {
        JsonNode result = DPUtil.parseJSON(SandboxAvailability.echo());

        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_CODE, result.at("/code").asInt());
        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_MESSAGE, result.at("/message").asText());
    }

    @Test
    public void binaryEndpointWritesSameUnavailableResponse() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));

        SandboxAvailability.write(response);

        verify(response).setStatus(HttpServletResponse.SC_OK);
        JsonNode result = DPUtil.parseJSON(body.toString());
        Assert.assertEquals(SandboxAvailability.UNAVAILABLE_CODE, result.at("/code").asInt());
    }
}
