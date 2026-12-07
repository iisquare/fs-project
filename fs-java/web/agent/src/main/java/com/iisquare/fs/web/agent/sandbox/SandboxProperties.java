package com.iisquare.fs.web.agent.sandbox;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SandboxProperties {

    @Value("${fs.agent.sandbox.enabled:false}")
    private boolean enabled;
    @Value("${fs.agent.sandbox.controlUrl:http://127.0.0.1:18080}")
    private String controlUrl;
    @Value("${fs.agent.sandbox.controlToken:}")
    private String controlToken;
    @Value("${fs.agent.sandbox.fileBaseUrl:http://host.k3d.internal:7812}")
    private String fileBaseUrl;
    @Value("${fs.agent.sandbox.fileFetchBaseUrl:http://127.0.0.1:7812}")
    private String fileFetchBaseUrl;
    @Value("${fs.agent.sandbox.connectTimeout:5000}")
    private int connectTimeout;
    @Value("${fs.agent.sandbox.requestTimeout:600000}")
    private int requestTimeout;

    public boolean isEnabled() {
        return enabled;
    }

    public String getControlUrl() {
        return controlUrl;
    }

    public String getControlToken() {
        return controlToken;
    }

    public String getFileBaseUrl() {
        return fileBaseUrl;
    }

    public String getFileFetchBaseUrl() {
        return fileFetchBaseUrl;
    }

    public int getConnectTimeout() {
        return connectTimeout;
    }

    public int getRequestTimeout() {
        return requestTimeout;
    }
}
