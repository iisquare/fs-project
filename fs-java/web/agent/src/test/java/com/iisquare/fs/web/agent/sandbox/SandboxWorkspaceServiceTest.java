package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.DPUtil;
import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SandboxWorkspaceServiceTest {

    @Test
    public void directoryArchiveContainsNestedFilesAndEmptyDirectories() throws Exception {
        SandboxProperties properties = mock(SandboxProperties.class);
        SandboxControlClient client = mock(SandboxControlClient.class);
        when(properties.isEnabled()).thenReturn(true);
        when(client.stat(1, "docs")).thenReturn(DPUtil.objectNode().put("dir", true));
        when(client.list(1, "docs")).thenReturn(listing(
                entry("docs/guide.txt", false),
                entry("docs/archive", true)
        ));
        when(client.list(1, "docs/archive")).thenReturn(listing(
                entry("docs/archive/readme.md", false),
                entry("docs/archive/empty", true)
        ));
        when(client.list(1, "docs/archive/empty")).thenReturn(listing());
        when(client.download(1, "docs/guide.txt")).thenReturn(download("guide"));
        when(client.download(1, "docs/archive/readme.md")).thenReturn(download("readme"));

        SandboxWorkspaceService service = service(properties, client);
        SandboxWorkspaceService.DirectoryArchive archive =
                service.prepareDirectoryArchive(1, Set.of(), "docs");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        service.writeDirectoryArchive(1, archive, output);

        Map<String, String> entries = unzip(output.toByteArray());
        Assert.assertTrue(entries.containsKey("docs/"));
        Assert.assertTrue(entries.containsKey("docs/archive/"));
        Assert.assertTrue(entries.containsKey("docs/archive/empty/"));
        Assert.assertEquals("guide", entries.get("docs/guide.txt"));
        Assert.assertEquals("readme", entries.get("docs/archive/readme.md"));
    }

    @Test
    public void truncatedListingRejectsIncompleteArchive() {
        SandboxProperties properties = mock(SandboxProperties.class);
        SandboxControlClient client = mock(SandboxControlClient.class);
        when(properties.isEnabled()).thenReturn(true);
        when(client.stat(1, "docs")).thenReturn(DPUtil.objectNode().put("dir", true));
        ObjectNode listing = listing(entry("docs/a.txt", false));
        listing.put("truncated", true);
        when(client.list(1, "docs")).thenReturn(listing);

        IllegalStateException error = Assert.assertThrows(IllegalStateException.class,
                () -> service(properties, client).prepareDirectoryArchive(1, Set.of(), "docs"));
        Assert.assertTrue(error.getMessage().contains("无法完整下载"));
    }

    private SandboxWorkspaceService service(SandboxProperties properties, SandboxControlClient client) {
        SandboxWorkspaceService service = new SandboxWorkspaceService();
        service.properties = properties;
        service.client = client;
        return service;
    }

    private ObjectNode listing(ObjectNode... entries) {
        ObjectNode listing = DPUtil.objectNode();
        var array = listing.putArray("entries");
        for (ObjectNode entry : entries) array.add(entry);
        return listing;
    }

    private ObjectNode entry(String path, boolean dir) {
        return DPUtil.objectNode().put("path", path).put("dir", dir);
    }

    private SandboxControlClient.SandboxDownload download(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        return new SandboxControlClient.SandboxDownload(
                new ByteArrayInputStream(bytes),
                "application/octet-stream",
                "",
                bytes.length
        );
    }

    private Map<String, String> unzip(byte[] bytes) throws Exception {
        Map<String, String> result = new LinkedHashMap<>();
        try (ZipInputStream input = new ZipInputStream(
                new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while (null != (entry = input.getNextEntry())) {
                result.put(entry.getName(), entry.isDirectory()
                        ? "" : new String(input.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return result;
    }
}
