package com.iisquare.fs.web.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.web.agent.sandbox.SandboxControlClient;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Set;

/** 管理员维护共享技能 PVC 中的目录与文件。 */
@Service
public class SharedSkillFileService {

    @Autowired
    SandboxProperties properties;
    @Autowired
    SandboxControlClient client;
    @Autowired
    SharedSkillService sharedSkillService;

    protected void requireEnabled() {
        if (!properties.isEnabled()) throw new IllegalStateException("沙箱功能未启用");
    }

    public JsonNode list(String path) {
        requireEnabled();
        return client.sharedFileList(path);
    }

    public JsonNode mkdir(String path) {
        requireEnabled();
        return client.sharedFileMkdir(path);
    }

    public JsonNode delete(String path) {
        requireEnabled();
        requireUnprotected(path, "删除");
        return client.sharedFileDelete(path);
    }

    public JsonNode copy(String from, String to, boolean overwrite) {
        requireEnabled();
        requireUnprotected(to, "覆盖");
        return client.sharedFileTransfer("copy", from, to, overwrite);
    }

    public JsonNode move(String from, String to, boolean overwrite) {
        requireEnabled();
        requireUnprotected(from, "移动或重命名");
        requireUnprotected(to, "覆盖");
        return client.sharedFileTransfer("move", from, to, overwrite);
    }

    public JsonNode upload(String path, MultipartFile file) throws IOException {
        requireEnabled();
        return client.sharedFileUpload(path, file);
    }

    public JsonNode usage() {
        requireEnabled();
        return client.sharedFileUsage();
    }

    public SandboxControlClient.SandboxDownload download(String path, boolean directory)
            throws IOException, InterruptedException {
        requireEnabled();
        return client.sharedFileDownload(path, directory);
    }

    protected void requireUnprotected(String path, String action) {
        String normalized = null == path ? "" : path.replace('\\', '/').replaceAll("^/+", "");
        int slash = normalized.indexOf('/');
        String top = slash < 0 ? normalized : normalized.substring(0, slash);
        if (top.isEmpty()) return;
        Set<String> protectedNames = sharedSkillService.installedDirectoryNames();
        if (!normalized.contains("/") && protectedNames.contains(top)) {
            throw new IllegalStateException("技能目录「" + top + "」已安装，不能直接"
                    + action + "；请先从共享空间卸载");
        }
    }
}
