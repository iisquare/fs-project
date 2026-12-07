package com.iisquare.fs.web.agent.controller;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.agent.service.AgenticService;
import com.iisquare.fs.web.agent.entity.AgenticDialog;
import com.iisquare.fs.web.agent.sandbox.SandboxAvailability;
import com.iisquare.fs.web.agent.sandbox.SandboxControlClient;
import com.iisquare.fs.web.agent.sandbox.SandboxProperties;
import com.iisquare.fs.web.agent.sandbox.SandboxWorkspaceService;
import com.iisquare.fs.web.core.rbac.ApiKeyAuth;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import com.iisquare.fs.web.core.rbac.Permission;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 智能体编排接口，权限键为 agent:agentic:*
 *
 * - list/info/config/run/invoke：agent:agentic:
 * - save/publish：agent:agentic:add 或 agent:agentic:modify
 * - delete：agent:agentic:delete
 * - invoke 还允许通过 x-api-key 调用，stream=true 时返回 SSE；密钥与生效用户由业务服务校验
 */
@RestController
@RequestMapping("/agentic")
public class AgenticController extends PermitControllerBase {

    @Autowired
    AgenticService agenticService;
    @Autowired
    SandboxWorkspaceService sandboxWorkspaceService;
    @Autowired
    SandboxProperties sandboxProperties;
    @Autowired
    DefaultRbacService rbacService;

    @RequestMapping("/list")
    @Permission("")
    public String listAction(@RequestBody Map<String, Object> param) {
        ObjectNode result = agenticService.search(param,
                DPUtil.buildMap("withUserInfo", true, "withStatusText", true));
        return ApiUtil.echoResult(0, null, result);
    }

    /**
     * 用户对话页可用的编排应用：已发布、状态启用，且授权角色命中当前用户
     */
    @RequestMapping("/authorized")
    @Permission("")
    public String authorizedAction(HttpServletRequest request) {
        return ApiUtil.echoResult(agenticService.authorized(request));
    }

    @RequestMapping("/info")
    @Permission("")
    public String infoAction(@RequestParam Map<?, ?> param) {
        int id = DPUtil.parseInt(param.get("id"));
        ObjectNode info = agenticService.detail(id);
        if (null == info) return ApiUtil.echoResult(404, null, id);
        return ApiUtil.echoResult(0, null, info);
    }

    @RequestMapping("/save")
    @Permission({"add", "modify"})
    public String saveAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        return ApiUtil.echoResult(agenticService.save(param, request));
    }

    @RequestMapping("/publish")
    @Permission({"add", "modify"})
    public String publishAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        return ApiUtil.echoResult(agenticService.publish(param, request));
    }

    @RequestMapping("/delete")
    @Permission
    public String deleteAction(@RequestBody Map<?, ?> param) {
        List<Integer> ids = DPUtil.parseIntList(param.get("ids"));
        return ApiUtil.echoResult(agenticService.remove(ids));
    }

    @RequestMapping("/config")
    @Permission("")
    public String configAction(ModelMap model) {
        model.put("status", agenticService.status());
        model.put("sorts", agenticService.sorts());
        model.put("sandboxEnabled", sandboxProperties.isEnabled());
        return ApiUtil.echoResult(0, null, model);
    }

    /**
     * 当前 Agentic 服务密钥获授权的模型清单，供编排节点的模型选择使用。
     * 该列表从模型网关获取，不包含供应商地址、配置或密钥。
     */
    @RequestMapping("/models")
    @Permission("")
    public String modelsAction(@RequestBody(required = false) Map<String, Object> param) {
        return ApiUtil.echoResult(agenticService.models(null == param ? new HashMap<>() : param));
    }

    @RequestMapping("/run")
    @Permission("")
    public String runAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        return ApiUtil.echoResult(agenticService.run(param, request));
    }

    /**
     * 流式调试运行：模型节点的增量内容实时推送（SSE），结束后推送运行结果
     * 事件格式：{ type: delta|done|error, data: ... }
     */
    @RequestMapping("/runStream")
    @Permission("")
    public SseEmitter runStreamAction(@RequestBody Map<?, ?> param, HttpServletRequest request,
                                      HttpServletResponse response) {
        return agenticService.runStream(param, request, response);
    }

    /**
     * 调试运行的文件上传：走文件服务存储，返回文件标识、原始名称、类型等信息，
     * 与开始节点 files 数组的元素结构一致
     */
    @PostMapping("/upload")
    @Permission("")
    public String uploadAction(HttpServletRequest request, @RequestPart("file") MultipartFile file) {
        return ApiUtil.echoResult(agenticService.upload(file, request));
    }

    @RequestMapping("/workspace/list")
    @Permission("")
    public String workspaceListAction(@RequestBody Map<?, ?> param, HttpServletRequest request) throws Exception {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.list(workspaceUid(request), workspaceRoles(request),
                        DPUtil.parseString(param.get("path"))));
    }

    @RequestMapping("/workspace/stat")
    @Permission("")
    public String workspaceStatAction(@RequestBody Map<?, ?> param, HttpServletRequest request) throws Exception {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.stat(workspaceUid(request), workspaceRoles(request),
                        DPUtil.parseString(param.get("path"))));
    }

    @RequestMapping("/workspace/mkdir")
    @Permission("")
    public String workspaceMkdirAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.mkdir(workspaceUid(request), workspaceRoles(request),
                        DPUtil.parseString(param.get("path"))));
    }

    @RequestMapping("/workspace/delete")
    @Permission("")
    public String workspaceDeleteAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.delete(workspaceUid(request), workspaceRoles(request),
                        DPUtil.parseString(param.get("path"))));
    }

    @RequestMapping("/workspace/copy")
    @Permission("")
    public String workspaceCopyAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.copy(workspaceUid(request), workspaceRoles(request),
                        DPUtil.parseString(param.get("from")), DPUtil.parseString(param.get("to")),
                        DPUtil.parseBoolean(param.get("overwrite"))));
    }

    @RequestMapping("/workspace/move")
    @Permission("")
    public String workspaceMoveAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.move(workspaceUid(request), workspaceRoles(request),
                        DPUtil.parseString(param.get("from")), DPUtil.parseString(param.get("to")),
                        DPUtil.parseBoolean(param.get("overwrite"))));
    }

    @RequestMapping("/workspace/usage")
    @Permission("")
    public String workspaceUsageAction(HttpServletRequest request) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.usage(workspaceUid(request), workspaceRoles(request)));
    }

    /** 重启当前用户 runtime，并按当前角色重新解析共享技能挂载。 */
    @RequestMapping("/workspace/restart")
    @Permission("")
    public String workspaceRestartAction(HttpServletRequest request) {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.restart(workspaceUid(request), workspaceRoles(request)));
    }

    @PostMapping("/workspace/upload")
    @Permission("")
    public String workspaceUploadAction(@RequestPart("file") MultipartFile file,
                                        @RequestParam String path,
                                        HttpServletRequest request) throws Exception {
        if (!sandboxProperties.isEnabled()) return SandboxAvailability.echo();
        return ApiUtil.echoResult(0, null,
                sandboxWorkspaceService.upload(workspaceUid(request), workspaceRoles(request), path, file));
    }

    @GetMapping("/workspace/download")
    @Permission("")
    public void workspaceDownloadAction(@RequestParam String path, HttpServletRequest request,
                                        HttpServletResponse response) throws Exception {
        if (!sandboxProperties.isEnabled()) {
            SandboxAvailability.write(response);
            return;
        }
        SandboxControlClient.SandboxDownload download =
                sandboxWorkspaceService.download(workspaceUid(request), workspaceRoles(request), path);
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

    /**
     * 将指定目录（含子目录）完整打包为 ZIP。目录树在写响应前读取并校验，
     * 条目超限或读取被截断时返回正常错误，不生成缺文件的压缩包。
     *
     * 前端使用 POST /workspace/archive，避免 URL 中的 download 关键字被迅雷等
     * 浏览器下载扩展拦截；保留旧 GET 地址以兼容已发布的客户端。
     */
    @GetMapping("/workspace/downloadDirectory")
    @Permission("")
    public void workspaceDownloadDirectoryAction(@RequestParam(defaultValue = "") String path,
                                                 HttpServletRequest request,
                                                 HttpServletResponse response) throws Exception {
        writeWorkspaceDirectoryArchive(path, request, response);
    }

    @PostMapping("/workspace/archive")
    @Permission("")
    public void workspaceArchiveAction(@RequestBody Map<String, Object> param,
                                       HttpServletRequest request,
                                       HttpServletResponse response) throws Exception {
        writeWorkspaceDirectoryArchive(DPUtil.parseString(param.get("path")), request, response);
    }

    protected void writeWorkspaceDirectoryArchive(String path,
                                                  HttpServletRequest request,
                                                  HttpServletResponse response) throws Exception {
        if (!sandboxProperties.isEnabled()) {
            SandboxAvailability.write(response);
            return;
        }
        int uid = workspaceUid(request);
        SandboxWorkspaceService.DirectoryArchive archive =
                sandboxWorkspaceService.prepareDirectoryArchive(uid, workspaceRoles(request), path);
        String filename = workspaceArchiveFilename(path);
        String encodedName = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        String fallbackName = filename.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "_");
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition",
                "attachment; filename=\"" + fallbackName + "\"; filename*=UTF-8''" + encodedName);
        response.setHeader("Cache-Control", "no-store");
        sandboxWorkspaceService.writeDirectoryArchive(uid, archive, response.getOutputStream());
    }

    protected String workspaceArchiveFilename(String path) {
        String value = DPUtil.parseString(path).trim();
        int index = value.lastIndexOf('/');
        if (index >= 0) value = value.substring(index + 1);
        return (DPUtil.empty(value) ? "个人空间" : value) + ".zip";
    }

    protected int workspaceUid(HttpServletRequest request) {
        int uid = rbacService.uid(request);
        if (uid < 1) throw new IllegalStateException("当前调用没有可用的用户身份");
        return uid;
    }

    protected Set<Integer> workspaceRoles(HttpServletRequest request) {
        com.fasterxml.jackson.databind.JsonNode identity = rbacService.identity(request);
        if (null == identity || identity.isNull() || !identity.isObject()) return new LinkedHashSet<>();
        return new LinkedHashSet<>(DPUtil.values(identity.at("/roles"), Integer.class, "id"));
    }

    @RequestMapping("/invoke")
    @ApiKeyAuth
    @Permission("")
    public Object invokeAction(@RequestBody Map<?, ?> param, HttpServletRequest request,
                               HttpServletResponse response) {
        if (DPUtil.parseBoolean(param.get("stream"))) {
            return agenticService.invokeStream(param, request, response);
        }
        return ApiUtil.echoResult(agenticService.invokeSync(param, request));
    }

    /**
     * 停止当前用户正在运行的流式编排。请求体：{ runId }，与 invoke 流式请求里的 runId 一致。
     */
    @RequestMapping("/stop")
    @Permission("")
    public String stopAction(@RequestBody Map<?, ?> param, HttpServletRequest request) {
        return ApiUtil.echoResult(agenticService.stopStream(DPUtil.parseString(param.get("runId")), request));
    }

    /**
     * 运行日志列表：不返回入参、输出与步骤等大字段
     */
    @RequestMapping("/logList")
    @Permission("")
    public String logListAction(@RequestBody Map<String, Object> param, HttpServletRequest request) {
        ObjectNode result = agenticService.logSearch(param, DPUtil.buildMap("withUserInfo", true), request);
        return ApiUtil.echoResult(0, null, result);
    }

    /**
     * 运行日志详情：含入参、输出与逐节点执行步骤
     */
    @RequestMapping("/logInfo")
    @Permission("")
    public String logInfoAction(@RequestBody Map<String, Object> param, HttpServletRequest request) {
        ObjectNode info = agenticService.logInfo(DPUtil.parseInt(param.get("id")), request);
        if (null == info) return ApiUtil.echoResult(1404, "日志不存在", null);
        return ApiUtil.echoResult(0, null, info);
    }

    /**
     * 删除运行日志
     */
    @RequestMapping("/logDelete")
    @Permission("delete")
    public String logDeleteAction(@RequestBody Map<String, Object> param, HttpServletRequest request) {
        List<Integer> ids = DPUtil.parseIntList(param.get("ids"));
        return ApiUtil.echoResult(agenticService.logRemove(ids, request));
    }

    /**
     * 会话列表：调试运行与发布应用的对话历史，支持按标题检索
     */
    @RequestMapping("/chatList")
    @Permission("")
    public String chatListAction(@RequestBody Map<String, Object> param, HttpServletRequest request) {
        ObjectNode result = agenticService.chatSearch(param, DPUtil.buildMap("withUserInfo", true), request);
        return ApiUtil.echoResult(0, null, result);
    }

    /**
     * 会话详情：消息列表与每轮运行日志，可继续对话（继续调用 run / invoke 并带上 chatId）
     */
    @RequestMapping("/chatInfo")
    @Permission("")
    public String chatInfoAction(@RequestBody Map<String, Object> param, HttpServletRequest request) {
        ObjectNode info = agenticService.chatInfo(DPUtil.parseInt(param.get("id")), request);
        if (null == info) return ApiUtil.echoResult(1404, "会话不存在", null);
        return ApiUtil.echoResult(0, null, info);
    }

    /**
     * 删除会话：连同消息与运行日志一起清理
     */
    @RequestMapping("/chatDelete")
    @Permission("delete")
    public String chatDeleteAction(@RequestBody Map<String, Object> param, HttpServletRequest request) {
        List<Integer> ids = DPUtil.parseIntList(param.get("ids"));
        return ApiUtil.echoResult(agenticService.chatRemove(ids, request));
    }

    /**
     * 消息反馈：对助手回复点赞/点踩（可附标签与说明），再次提交同一情绪表示取消
     */
    @RequestMapping("/chatFeedback")
    @Permission("")
    public String chatFeedbackAction(@RequestBody Map<String, Object> param, HttpServletRequest request) {
        AgenticDialog dialog = agenticService.chatFeedback(DPUtil.parseInt(param.get("id")),
                DPUtil.parseString(param.get("emotion")), DPUtil.parseString(param.get("tag")),
                DPUtil.parseString(param.get("content")), request);
        if (null == dialog) return ApiUtil.echoResult(1404, "消息不存在", null);
        ObjectNode data = DPUtil.objectNode();
        data.put("id", dialog.getId());
        data.put("feedbackEmotion", DPUtil.parseString(dialog.getFeedbackEmotion()));
        data.put("feedbackTag", DPUtil.parseString(dialog.getFeedbackTag()));
        data.put("feedbackContent", DPUtil.parseString(dialog.getFeedbackContent()));
        data.put("feedbackTime", null == dialog.getFeedbackTime() ? 0L : dialog.getFeedbackTime());
        return ApiUtil.echoResult(0, null, data);
    }

    /**
     * 流程统计：会话数量与对话轮次按时间轴聚合，另出流程排名与用户排名
     * 入参：beginTime / endTime（毫秒）、agenticId、uid、type（draft / published）、
     * deleted（only 已删除 / without 未删除 / 空 全部）、status（success 成功 / failed 失败 / 空 全部）、
     * aggregation（hour / day / week / month）
     * 区间上限：整体 1 年；按小时的区间不超过 31 天
     */
    @RequestMapping("/statistic")
    @Permission("modify")
    public String statisticAction(@RequestBody(required = false) Map<String, Object> param) {
        return ApiUtil.echoResult(agenticService.statistic(null == param ? new HashMap<>() : param));
    }

}
