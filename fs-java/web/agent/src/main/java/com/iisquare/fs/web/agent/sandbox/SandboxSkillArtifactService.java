package com.iisquare.fs.web.agent.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.web.util.RpcUtil;
import com.iisquare.fs.web.agent.entity.Skill;
import com.iisquare.fs.web.agent.entity.SkillVersion;
import com.iisquare.fs.web.core.rpc.FileRpc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 共享技能版本的稳定标识与文件服务下载地址。 */
@Service
public class SandboxSkillArtifactService {

    /** 文件服务签名默认有效 5 分钟；缓存 2 分钟，给 Job 调度和下载留出充足有效期。 */
    private static final long PACKAGE_URL_CACHE_MILLIS = 2 * 60 * 1000L;

    @Autowired
    SandboxProperties properties;
    @Autowired
    FileRpc fileRpc;

    private final Map<String, CachedPackageUrl> packageUrls = new ConcurrentHashMap<>();

    public ObjectNode installSpec(Skill skill, SkillVersion version, String name) {
        String url = packageUrl(version, true);
        if (DPUtil.empty(url)) {
            throw new IllegalStateException("共享技能「"
                    + DPUtil.parseString(skill.getName())
                    + "」的包地址解析失败，请确认文件服务已启动并可从 Agent 访问");
        }
        ObjectNode item = mountSpec(skill, version, name,
                null == version.getUpdatedTime() ? 0L : version.getUpdatedTime());
        item.put("url", url);
        return item;
    }

    /** runtime 只描述已安装版本，不访问文件服务，也不触发任何安装检测。 */
    public ObjectNode mountSpec(Skill skill, SkillVersion version, String name, long generation) {
        ObjectNode item = DPUtil.objectNode();
        item.put("id", skill.getId());
        item.put("versionId", version.getId());
        item.put("name", name);
        item.put("version", DPUtil.parseString(version.getName()));
        item.put("description", DPUtil.parseString(skill.getDescription()));
        item.put("generation", generation);
        return item;
    }

    public String packageUrl(SkillVersion version, boolean forSandbox) {
        String cacheKey = version.getId() + ":" + forSandbox;
        CachedPackageUrl cached = packageUrls.get(cacheKey);
        long now = System.currentTimeMillis();
        if (null != cached && cached.expiresAt() > now) return cached.url();
        Map<String, Object> result = RpcUtil.result(fileRpc.get("/file/download",
                DPUtil.buildMap("id", version.getFileId())));
        if (ApiUtil.failed(result)) return "";
        JsonNode data = RpcUtil.data(result, true);
        String value = null == data ? "" : (data.isTextual() ? data.asText("") : DPUtil.stringify(data));
        if (DPUtil.empty(value)) return "";
        String base = DPUtil.parseString(forSandbox
                ? properties.getFileBaseUrl() : properties.getFileFetchBaseUrl());
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (value.startsWith("http://") || value.startsWith("https://")) {
            URI uri = URI.create(value);
            String pathAndQuery = null == uri.getRawPath() ? "" : uri.getRawPath();
            if (null != uri.getRawQuery()) pathAndQuery += "?" + uri.getRawQuery();
            value = base + pathAndQuery;
        } else {
            if (!value.startsWith("/")) value = "/" + value;
            value = base + value;
        }
        packageUrls.put(cacheKey, new CachedPackageUrl(value, now + PACKAGE_URL_CACHE_MILLIS));
        return value;
    }

    private record CachedPackageUrl(String url, long expiresAt) {
    }
}
