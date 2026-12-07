package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class SandboxWorkspaceService {

    private static final int MAX_ARCHIVE_ENTRIES = 20_000;
    private static final int MAX_ARCHIVE_DEPTH = 64;

    @Autowired
    SandboxProperties properties;
    @Autowired
    SandboxControlClient client;
    @Autowired
    SandboxSkillCatalog skillCatalog;
    public JsonNode ensure(int uid, java.util.Set<Integer> roleIds) {
        if (!properties.isEnabled()) throw new IllegalStateException("沙箱功能未启用");
        return client.ensureWorkspace(uid);
    }

    public JsonNode restart(int uid, java.util.Set<Integer> roleIds) {
        if (!properties.isEnabled()) throw new IllegalStateException("沙箱功能未启用");
        return client.restart(uid, skillCatalog.mountable(roleIds));
    }

    public JsonNode list(int uid, java.util.Set<Integer> roleIds, String path) throws IOException {
        ensure(uid, roleIds);
        return client.list(uid, path);
    }

    public JsonNode stat(int uid, java.util.Set<Integer> roleIds, String path) throws IOException {
        ensure(uid, roleIds);
        return client.stat(uid, path);
    }

    public JsonNode mkdir(int uid, java.util.Set<Integer> roleIds, String path) {
        ensure(uid, roleIds);
        return client.mkdir(uid, path);
    }

    public JsonNode delete(int uid, java.util.Set<Integer> roleIds, String path) {
        ensure(uid, roleIds);
        return client.delete(uid, path);
    }

    public JsonNode copy(int uid, java.util.Set<Integer> roleIds, String from, String to, boolean overwrite) {
        ensure(uid, roleIds);
        return client.transfer(uid, "copy", from, to, overwrite);
    }

    public JsonNode move(int uid, java.util.Set<Integer> roleIds, String from, String to, boolean overwrite) {
        ensure(uid, roleIds);
        return client.transfer(uid, "move", from, to, overwrite);
    }

    public JsonNode upload(int uid, java.util.Set<Integer> roleIds, String path, MultipartFile file) throws IOException {
        ensure(uid, roleIds);
        return client.upload(uid, path, file);
    }

    public SandboxControlClient.SandboxDownload download(int uid, java.util.Set<Integer> roleIds, String path)
            throws IOException, InterruptedException {
        ensure(uid, roleIds);
        return client.download(uid, path);
    }

    /**
     * 下载目录前先完整读取目录树，避免响应已经开始后再因路径或条目超限失败。
     * 列表接口单层最多返回 2000 项；遇到截断时直接拒绝，不能把不完整的压缩包交给用户。
     */
    public DirectoryArchive prepareDirectoryArchive(int uid, java.util.Set<Integer> roleIds, String path) {
        ensure(uid, roleIds);
        String root = normalizeArchivePath(path);
        JsonNode info = client.stat(uid, root);
        if (!info.path("dir").asBoolean(false)) {
            throw new IllegalArgumentException("目标不是目录：" + path);
        }
        List<ArchiveItem> items = new ArrayList<>();
        collectArchiveItems(uid, root, items, 0);
        return new DirectoryArchive(root, List.copyOf(items));
    }

    public void writeDirectoryArchive(int uid, DirectoryArchive archive, OutputStream output)
            throws IOException, InterruptedException {
        ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8);
        if (null != archive && !archive.root().isEmpty()) {
            writeDirectoryEntry(zip, archive.root());
        }
        if (null != archive) {
            for (ArchiveItem item : archive.items()) {
                if (item.dir()) {
                    writeDirectoryEntry(zip, item.path());
                    continue;
                }
                zip.putNextEntry(new ZipEntry(item.path()));
                SandboxControlClient.SandboxDownload download = client.download(uid, item.path());
                try (InputStream input = download.stream()) {
                    input.transferTo(zip);
                }
                zip.closeEntry();
            }
        }
        zip.finish();
        zip.flush();
    }

    protected void collectArchiveItems(int uid, String path, List<ArchiveItem> items, int depth) {
        if (depth > MAX_ARCHIVE_DEPTH) {
            throw new IllegalStateException("目录层级超过下载上限（" + MAX_ARCHIVE_DEPTH + " 层）");
        }
        JsonNode listing = client.list(uid, path);
        if (listing.path("truncated").asBoolean(false)) {
            throw new IllegalStateException("目录条目超过单次读取上限，无法完整下载，请拆分目录后重试");
        }
        for (JsonNode row : listing.path("entries")) {
            String entryPath = normalizeArchivePath(row.path("path").asText(""));
            if (entryPath.isEmpty()) continue;
            boolean dir = row.path("dir").asBoolean(false);
            if (items.size() >= MAX_ARCHIVE_ENTRIES) {
                throw new IllegalStateException("目录文件数超过下载上限（" + MAX_ARCHIVE_ENTRIES + " 项），请拆分目录后重试");
            }
            items.add(new ArchiveItem(entryPath, dir));
            if (dir) collectArchiveItems(uid, entryPath, items, depth + 1);
        }
    }

    protected String normalizeArchivePath(String path) {
        if (null == path) return "";
        String value = path.trim();
        while (value.startsWith("/")) value = value.substring(1);
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (value.isEmpty()) return "";
        if (value.contains("\\")) {
            throw new IllegalStateException("目录路径包含非法分隔符：" + path);
        }
        String[] parts = value.split("/", -1);
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
                throw new IllegalStateException("目录路径不合法：" + path);
            }
            if (part.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)) {
                throw new IllegalStateException("目录路径包含不可见字符：" + path);
            }
        }
        return value;
    }

    protected void writeDirectoryEntry(ZipOutputStream zip, String path) throws IOException {
        zip.putNextEntry(new ZipEntry(path.endsWith("/") ? path : path + "/"));
        zip.closeEntry();
    }

    public JsonNode usage(int uid, java.util.Set<Integer> roleIds) {
        ensure(uid, roleIds);
        return client.usage(uid);
    }

    public record ArchiveItem(String path, boolean dir) {
    }

    public record DirectoryArchive(String root, List<ArchiveItem> items) {
    }
}
