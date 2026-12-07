package com.iisquare.fs.web.agent.controller;

import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxControlClient;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.service.SharedSkillFileService;
import com.iisquare.fs.web.core.rbac.Permission;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.Map;

@RestController
@RequestMapping("/skillShared/files")
public class SharedSkillFileController extends PermitControllerBase {

    @Autowired
    SharedSkillFileService fileService;
    @Autowired
    SandboxProperties sandboxProperties;

    @RequestMapping("/list")
    @Permission("agent:skill:")
    public String listAction(@RequestBody Map<?, ?> param) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null, fileService.list(DPUtil.parseString(param.get("path"))));
    }

    @RequestMapping("/mkdir")
    @Permission("agent:skill:modify")
    public String mkdirAction(@RequestBody Map<?, ?> param) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null, fileService.mkdir(DPUtil.parseString(param.get("path"))));
    }

    @RequestMapping("/delete")
    @Permission("agent:skill:delete")
    public String deleteAction(@RequestBody Map<?, ?> param) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null, fileService.delete(DPUtil.parseString(param.get("path"))));
    }

    @RequestMapping("/copy")
    @Permission("agent:skill:modify")
    public String copyAction(@RequestBody Map<?, ?> param) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null, fileService.copy(
                DPUtil.parseString(param.get("from")),
                DPUtil.parseString(param.get("to")),
                DPUtil.parseBoolean(param.get("overwrite"))));
    }

    @RequestMapping("/move")
    @Permission("agent:skill:modify")
    public String moveAction(@RequestBody Map<?, ?> param) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null, fileService.move(
                DPUtil.parseString(param.get("from")),
                DPUtil.parseString(param.get("to")),
                DPUtil.parseBoolean(param.get("overwrite"))));
    }

    @PostMapping("/upload")
    @Permission("agent:skill:modify")
    public String uploadAction(@RequestPart("file") MultipartFile file,
                               @RequestParam String path) throws Exception {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null, fileService.upload(path, file));
    }

    @GetMapping("/usage")
    @Permission("agent:skill:")
    public String usageAction() {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null, fileService.usage());
    }

    @GetMapping("/download")
    @Permission("agent:skill:")
    public void downloadAction(@RequestParam(defaultValue = "") String path,
                               HttpServletResponse response) throws Exception {
        if (!sandboxProperties.isEnabled()) {
            SandboxAvailability.write(response);
            return;
        }
        stream(fileService.download(path, false), response);
    }

    @GetMapping("/downloadDirectory")
    @Permission("agent:skill:")
    public void downloadDirectoryAction(@RequestParam(defaultValue = "") String path,
                                        HttpServletResponse response) throws Exception {
        if (!sandboxProperties.isEnabled()) {
            SandboxAvailability.write(response);
            return;
        }
        stream(fileService.download(path, true), response);
    }

    protected void stream(SandboxControlClient.SandboxDownload download,
                          HttpServletResponse response) throws Exception {
        response.setContentType(download.contentType());
        if (!DPUtil.empty(download.contentDisposition())) {
            response.setHeader("Content-Disposition", download.contentDisposition());
        }
        if (download.contentLength() >= 0) {
            response.setHeader("Content-Length", String.valueOf(download.contentLength()));
        }
        try (InputStream input = download.stream()) {
            input.transferTo(response.getOutputStream());
        }
    }
}
