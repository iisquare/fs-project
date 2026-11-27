package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.web.util.RpcUtil;
import com.iisquare.fs.web.core.file.StreamFileUploader;
import com.iisquare.fs.web.core.rpc.FileRpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * BI Excel 文件目录。
 *
 * 文件本体由文件服务保存，编排节点只记录文件标识。文件查询复用文件服务的
 * Archive 目录，通过固定溯源标识将 BI 上传的 Excel 与其他业务文件隔离。
 */
@Service
public class ExcelFileService {

    private static final Logger log = LoggerFactory.getLogger(ExcelFileService.class);
    private static final DateTimeFormatter DATE_PATH = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    @Autowired
    FileRpc fileRpc;
    @Autowired
    StreamFileUploader streamFileUploader;

    @Value("${fs.bi.excel.bucket:fs-bi}")
    String bucket;
    @Value("${fs.bi.excel.trace-identity:fs-bi-excel}")
    String traceIdentity;
    @Value("${fs.bi.excel.max-size:104857600}")
    long maxSize;

    /**
     * 上传 Excel 到文件服务，并保留文件服务返回的文件标识作为流程配置引用。
     */
    public Map<String, Object> upload(MultipartFile file) {
        if (null == file || file.isEmpty()) return ApiUtil.result(1001, "请选择 Excel 文件", null);
        String original = Optional.ofNullable(file.getOriginalFilename()).orElse("excel.xlsx").trim();
        String suffix = suffix(original);
        if (!".xls".equals(suffix) && !".xlsx".equals(suffix)) {
            return ApiUtil.result(1002, "仅支持 .xls、.xlsx 文件", original);
        }
        if (maxSize > 0 && file.getSize() > maxSize) {
            return ApiUtil.result(1003, "Excel 文件超过大小限制", maxSize);
        }
        String filepath = String.format("excel/%s/%s%s", LocalDate.now().format(DATE_PATH),
                UUID.randomUUID().toString().replace("-", ""), suffix);
        Map<String, Object> uploaded;
        try {
            uploaded = streamFileUploader.upload("/file/upload", DPUtil.buildMap(
                    "bucket", bucket,
                    "filepath", filepath,
                    "traceIdentity", traceIdentity,
                    "status", 1
            ), file, original, contentType(suffix));
        } catch (Exception e) {
            log.warn("upload bi excel failed", e);
            return ApiUtil.result(1502, "上传 Excel 到文件服务失败", e.getMessage());
        }
        if (ApiUtil.failed(uploaded)) return uploaded;
        JsonNode data = RpcUtil.data(uploaded, false);
        if (null == data || !data.isObject()) {
            cleanup(filepath);
            return ApiUtil.result(1500, "文件服务未返回文件信息", null);
        }
        ObjectNode formatted = format(data);
        if (DPUtil.empty(formatted.at("/fileId").asText(""))) {
            cleanup(filepath);
            return ApiUtil.result(1500, "文件服务未返回文件标识", data);
        }
        return ApiUtil.result(0, null, formatted);
    }

    /**
     * 分页查询历史上传的 BI Excel 文件。
     */
    public Map<String, Object> list(Map<String, Object> param) {
        Map<String, Object> query = new LinkedHashMap<>(null == param ? Map.of() : param);
        String keyword = DPUtil.trim(DPUtil.parseString(query.remove("keyword")));
        if (!DPUtil.empty(keyword)) query.put("name", keyword);
        query.put("bucket", bucket);
        query.put("traceIdentity", traceIdentity);
        query.put("status", 1);
        query.put("deleted", "without");
        Map<String, Object> result;
        try {
            result = RpcUtil.result(fileRpc.post("/archive/list", query));
        } catch (Exception e) {
            log.warn("query bi excel files failed", e);
            return ApiUtil.result(1502, "查询历史 Excel 文件失败", e.getMessage());
        }
        if (ApiUtil.failed(result)) return result;
        JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
        if (null == data || !data.isObject()) {
            return ApiUtil.result(1500, "文件服务返回格式异常", null);
        }
        ObjectNode output = ((ObjectNode) data).deepCopy();
        JsonNode rows = output.get("rows");
        if (null != rows && rows.isArray()) {
            ArrayNode formatted = DPUtil.arrayNode();
            for (JsonNode row : rows) formatted.add(format(row));
            output.set("rows", formatted);
        }
        return ApiUtil.result(0, null, output);
    }

    /**
     * 按文件标识签发短期远程下载地址，供计算引擎在本次执行中读取。
     */
    public String temporaryUrl(String fileId, int expire) {
        if (DPUtil.empty(fileId) || expire < 1) return null;
        ObjectNode param = DPUtil.objectNode();
        param.putObject(fileId).put("type", "file").put("expire", expire);
        Map<String, Object> result;
        try {
            result = RpcUtil.result(fileRpc.post("/file/url", param));
        } catch (Exception e) {
            log.warn("issue temporary excel url failed: file={}", fileId, e);
            return null;
        }
        if (ApiUtil.failed(result)) return null;
        JsonNode data = DPUtil.toJSON(ApiUtil.data(result, Object.class));
        if (null == data) return null;
        return DPUtil.trim(data.at("/" + fileId + "/url").asText(""));
    }

    /**
     * 删除 BI Excel 文件本体和文件服务记录。
     *
     * 删除前通过溯源标识和存储桶再次确认文件归属，避免把任意文件服务对象
     * 当成 BI Excel 删除。已引用该文件的节点会在后续运行时明确报错。
     */
    public Map<String, Object> delete(String fileId) {
        if (DPUtil.empty(fileId)) return ApiUtil.result(1001, "Excel 文件标识不能为空", fileId);
        JsonNode archive;
        try {
            JsonNode response = RpcUtil.json(fileRpc.post("/archive/info", DPUtil.buildMap("id", fileId)));
            if (null == response || response.at("/code").asInt(-1) != 0) {
                return ApiUtil.result(1004, "Excel 文件不存在或已删除", fileId);
            }
            archive = response.get("data");
        } catch (Exception e) {
            log.warn("query bi excel before delete failed: file={}", fileId, e);
            return ApiUtil.result(1502, "查询 Excel 文件失败", e.getMessage());
        }
        if (null == archive || !archive.isObject()
                || !fileId.equals(archive.at("/id").asText(""))
                || archive.at("/status").asInt(0) != 1
                || archive.at("/deletedTime").asLong(0) > 0
                || !bucket.equals(archive.at("/bucket").asText(""))
                || !traceIdentity.equals(archive.at("/traceIdentity").asText(""))) {
            return ApiUtil.result(1004, "Excel 文件不存在、已删除或不属于 BI 文件目录", fileId);
        }
        ArrayNode args = DPUtil.arrayNode();
        args.addObject()
                .put("id", fileId)
                .put("bucket", archive.at("/bucket").asText(""))
                .put("filepath", archive.at("/filepath").asText(""));
        try {
            Map<String, Object> result = RpcUtil.result(fileRpc.post("/file/delete", args));
            if (ApiUtil.failed(result)) return result;
            return ApiUtil.result(0, null, fileId);
        } catch (Exception e) {
            log.warn("delete bi excel failed: file={}", fileId, e);
            return ApiUtil.result(1502, "删除 Excel 文件失败", e.getMessage());
        }
    }

    private ObjectNode format(JsonNode row) {
        ObjectNode item = DPUtil.objectNode();
        String id = row.at("/id").asText("");
        item.put("id", id);
        item.put("fileId", id);
        item.put("name", row.at("/name").asText(""));
        item.put("bucket", row.at("/bucket").asText(""));
        item.put("suffix", row.at("/suffix").asText(""));
        item.put("type", row.at("/type").asText(""));
        item.put("size", row.at("/size").asLong(0));
        item.put("createdTime", row.at("/createdTime").asLong(0));
        item.put("uploadedTime", row.at("/createdTime").asLong(0));
        return item;
    }

    private void cleanup(String filepath) {
        if (DPUtil.empty(bucket) || DPUtil.empty(filepath)) return;
        try {
            ArrayNode args = DPUtil.arrayNode();
            args.addObject().put("bucket", bucket).put("filepath", filepath);
            fileRpc.post("/file/delete", args);
        } catch (Exception e) {
            log.warn("cleanup uploaded excel failed: bucket={}, filepath={}", bucket, filepath, e);
        }
    }

    private String suffix(String filename) {
        int index = filename.lastIndexOf('.');
        return index < 0 ? "" : filename.substring(index).toLowerCase(Locale.ROOT);
    }

    private String contentType(String suffix) {
        return ".xls".equals(suffix)
                ? "application/vnd.ms-excel"
                : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    }

}
