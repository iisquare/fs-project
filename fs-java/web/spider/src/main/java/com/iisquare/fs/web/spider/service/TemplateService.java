package com.iisquare.fs.web.spider.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ValidateUtil;
import com.iisquare.fs.base.jpa.mvc.JPAServiceBase;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import com.iisquare.fs.web.spider.dao.*;
import com.iisquare.fs.web.spider.entity.*;
import jakarta.persistence.Column;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;

@Service
public class TemplateService extends JPAServiceBase {

    @Autowired
    TemplateDao templateDao;
    @Autowired
    RateDao rateDao;
    @Autowired
    SiteDao siteDao;
    @Autowired
    WhitelistDao whitelistDao;
    @Autowired
    BlacklistDao blacklistDao;
    @Autowired
    PageDao pageDao;
    @Autowired
    InterceptDao interceptDao;
    @Autowired
    DefaultRbacService rbacService;
    @Autowired
    NodeService nodeService;
    @Autowired
    RateService rateService;
    @Autowired
    ProxyGroupService proxyGroupService;

    @Override
    public Map<String, String> sorts() {
        Map<String, String> sorts = new LinkedHashMap<>();
        sorts.put("id", "desc");
        sorts.put("status", "asc");
        sorts.put("sort", "desc");
        return sorts;
    }

    public Map<?, ?> status() {
        Map<Integer, String> status = new LinkedHashMap<>();
        status.put(1, "正常");
        status.put(2, "禁用");
        return status;
    }

    public Map<String, String> types() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("broad", "泛采集");
        types.put("single", "单页采集");
        types.put("smart", "智能采集");
        types.put("plan", "定向采集");
        return types;
    }

    public Template info(Integer id) {
        return info(templateDao, id);
    }

    public Map<String, Object> save(Map<?, ?> param, HttpServletRequest request) {
        int id = ValidateUtil.filterInteger(param.get("id"), 1, null, 0);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        if(DPUtil.empty(name)) return ApiUtil.result(1001, "名称异常", name);
        String type = DPUtil.trim(DPUtil.parseString(param.get("type")));
        if (!types().containsKey(type)) return ApiUtil.result(1002, "类型异常", type);
        int status = DPUtil.parseInt(param.get("status"));
        if(!status().containsKey(status)) return ApiUtil.result(1003, "状态异常", status);
        Template info;
        if(id > 0) {
            if(!rbacService.hasPermit(request, "modify")) return ApiUtil.result(9403, null, null);
            info = info(id);
            if(null == info) return ApiUtil.result(404, null, id);
        } else {
            if(!rbacService.hasPermit(request, "add")) return ApiUtil.result(9403, null, null);
            info = new Template();
            info.setType(type);
            info.setContent("");
        }
        info.setName(name);
        info.setRateId(DPUtil.parseInt(param.get("rateId")));
        info.setMaxThreads(DPUtil.parseInt(param.get("maxThreads")));
        info.setPriority(DPUtil.parseLong(param.get("priority")));
        info.setMinHalt(DPUtil.parseInt(param.get("minHalt")));
        info.setMaxHalt(DPUtil.parseInt(param.get("maxHalt")));
        info.setParams(DPUtil.stringify(param.get("params")));
        int proxyGroupId = DPUtil.parseInt(param.get("proxyGroupId"));
        if (proxyGroupId > 0 && null == proxyGroupService.info(proxyGroupId)) {
            return ApiUtil.result(1004, "代理分组不存在", proxyGroupId);
        }
        String proxyMode = DPUtil.trim(DPUtil.parseString(param.get("proxyMode"))).toLowerCase(Locale.ROOT);
        if (DPUtil.empty(proxyMode)) proxyMode = proxyGroupId > 0 ? "rotate" : "none";
        if (!Arrays.asList("none", "rotate", "sticky").contains(proxyMode)) {
            return ApiUtil.result(1005, "代理模式异常", proxyMode);
        }
        String stateMode = DPUtil.trim(DPUtil.parseString(param.get("stateMode"))).toLowerCase(Locale.ROOT);
        if (DPUtil.empty(stateMode)) stateMode = "none";
        if (!Arrays.asList("none", "template", "task").contains(stateMode)) {
            return ApiUtil.result(1006, "状态保持模式异常", stateMode);
        }
        if (proxyGroupId < 1) {
            proxyMode = "none";
            stateMode = "none";
        } else if (!"none".equals(stateMode)) {
            proxyMode = "sticky";
        }
        info.setProxyGroupId(proxyGroupId);
        info.setProxyMode(proxyMode);
        info.setStateMode(stateMode);
        info.setStateTtl(DPUtil.parseInt(param.get("stateTtl")));
        info.setSort(DPUtil.parseInt(param.get("sort")));
        info.setStatus(status);
        info.setDescription(DPUtil.parseString(param.get("description")));
        info = save(templateDao, info, rbacService.uid(request));
        return ApiUtil.result(0, null, DPUtil.firstNode(format(DPUtil.toArrayNode(info))));
    }

    public ObjectNode search(Map<String, Object> param, Map<?, ?> args) {
        ObjectNode result = search(templateDao, param, (Specification<Template>) (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            int id = DPUtil.parseInt(param.get("id"));
            if (id > 0) predicates.add(cb.equal(root.get("id"), id));
            int status = DPUtil.parseInt(param.get("status"));
            if (!"".equals(DPUtil.parseString(param.get("status")))) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
            if (!DPUtil.empty(name)) {
                predicates.add(cb.like(root.get("name"),  name));
            }
            String type = DPUtil.trim(DPUtil.parseString(param.get("type")));
            if (!DPUtil.empty(type)) {
                predicates.add(cb.equal(root.get("type"),  type));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }, Sort.by(Sort.Order.desc("sort"), Sort.Order.desc("id")), sorts().keySet());
        JsonNode rows = format(ApiUtil.rows(result));
        if(!DPUtil.empty(args.get("withUserInfo"))) {
            rbacService.fillUserInfo(rows, "createdUid", "updatedUid");
        }
        if(!DPUtil.empty(args.get("withStatusText"))) {
            fillStatus(rows, status());
        }
        if(!DPUtil.empty(args.get("withTypeText"))) {
            DPUtil.fillValues(rows, "type", "typeText", types());
        }
        if(!DPUtil.empty(args.get("withRateInfo"))) {
            rateService.fillInfo(rows, "rateId");
        }
        if(!DPUtil.empty(args.get("withProxyGroupInfo"))) {
            proxyGroupService.fillInfo(rows, "proxyGroupId");
        }
        return result;
    }

    public JsonNode format(JsonNode rows) {
        for (JsonNode row : rows) {
            ObjectNode node = (ObjectNode) row;
            node.replace("params", DPUtil.parseJSON(node.at("/params").asText(), k -> DPUtil.objectNode()));
            if (DPUtil.empty(node.at("/proxyMode").asText())) node.put("proxyMode", "none");
            if (DPUtil.empty(node.at("/stateMode").asText())) node.put("stateMode", "none");
            if (node.at("/proxyGroupId").isMissingNode()) node.put("proxyGroupId", 0);
        }
        return rows;
    }

    public Map<String, Object> delete(List<Integer> ids) {
        if (null == ids || ids.isEmpty()) return ApiUtil.result(0, null, 0);
        Map<String, Object> rates = removeByParentId(rateDao, "templateId", ids);
        if (ApiUtil.failed(rates)) return rates;
        Map<String, Object> sites = removeByParentId(siteDao, "templateId", ids);
        if (ApiUtil.failed(sites)) return sites;
        Map<String, Object> whitelists = removeByParentId(whitelistDao, "templateId", ids);
        if (ApiUtil.failed(whitelists)) return whitelists;
        Map<String, Object> blacklists = removeByParentId(blacklistDao, "templateId", ids);
        if (ApiUtil.failed(blacklists)) return blacklists;
        return remove(templateDao, ids);
    }

    public Map<String, Object> publish(Map<?, ?> param, HttpServletRequest request) {
        Template template = info(DPUtil.parseInt(param.get("id")));
        if (null == template || 1 != template.getStatus()) {
            return ApiUtil.result(1401, "模板不存在或已禁用", null);
        }
        if (null != template.getProxyGroupId() && template.getProxyGroupId() > 0) {
            ProxyGroup group = proxyGroupService.info(template.getProxyGroupId());
            if (null == group || !Integer.valueOf(1).equals(group.getStatus())) {
                return ApiUtil.result(1402, "模板引用的代理分组不存在或已禁用", group);
            }
            if (proxyGroupService.enabledChannels(group).isEmpty()) {
                return ApiUtil.result(1402, "代理分组未配置可用渠道", group);
            }
        }
        ObjectNode node = DPUtil.objectNode();
        node.put("id", template.getId());
        node.put("name", template.getName());
        node.put("type", template.getType());
        node.put("rateId", template.getRateId());
        node.put("maxThreads", template.getMaxThreads());
        node.put("priority", template.getPriority());
        node.put("minHalt", template.getMinHalt());
        node.put("maxHalt", template.getMaxHalt());
        node.put("proxyGroupId", template.getProxyGroupId());
        node.put("proxyMode", DPUtil.empty(template.getProxyMode()) ? "none" : template.getProxyMode());
        node.put("stateMode", DPUtil.empty(template.getStateMode()) ? "none" : template.getStateMode());
        node.put("stateTtl", template.getStateTtl());
        node.replace("params", DPUtil.parseJSON(template.getParams(), j -> DPUtil.objectNode()));
        int templateId = template.getId();
        if (Arrays.asList("broad", "single", "smart").contains(template.getType())) {
            ObjectNode sites = node.putObject("sites");
            List<Site> siteList = siteDao.findAll((Specification<Site>) (root, query, cb) -> cb.and(
                    cb.equal(root.get("templateId"), templateId),
                    cb.equal(root.get("status"), 1)
            ));
            for (Site site : siteList) {
                ObjectNode item = DPUtil.objectNode();
                item.put("id", site.getId());
                item.put("domain", site.getDomain());
                item.put("charset", site.getCharset());
                item.put("collection", site.getCollection());
                item.put("bucket", site.getBucket());
                item.put("bucket", site.getBucket());
                item.put("retainQuery", DPUtil.parseBoolean(site.getRetainQuery()));
                item.put("retainAnchor", DPUtil.parseBoolean(site.getRetainAnchor()));
                item.put("connectTimeout", site.getConnectTimeout());
                item.put("socketTimeout", site.getSocketTimeout());
                item.put("fetchMode", DPUtil.empty(site.getFetchMode()) ? "http" : site.getFetchMode());
                item.put("browserWaitUntil", DPUtil.empty(site.getBrowserWaitUntil())
                        ? "networkidle" : site.getBrowserWaitUntil());
                item.put("browserWaitSelector", site.getBrowserWaitSelector());
                item.put("browserTimeout", null == site.getBrowserTimeout() || site.getBrowserTimeout() <= 0
                        ? 30000 : site.getBrowserTimeout());
                item.put("iterateCount", site.getIterateCount());
                item.put("retryCount", site.getRetryCount());
                sites.replace(site.getDomain(), item);
            }
            ObjectNode whitelists = node.putObject("whitelists");
            List<Whitelist> whitelistList = whitelistDao.findAll((Specification<Whitelist>) (root, query, cb) -> cb.and(
                    cb.equal(root.get("templateId"), templateId),
                    cb.equal(root.get("status"), 1)
            ));
            for (Whitelist whitelist : whitelistList) {
                ObjectNode item = DPUtil.objectNode();
                item.put("id", whitelist.getId());
                item.put("domain", whitelist.getDomain());
                item.put("regexDomain", regexDomain(whitelist.getDomain()));
                item.put("path", whitelist.getPath());
                item.put("regexPath", regexPath(whitelist.getPath()));
                whitelists.replace(String.valueOf(whitelist.getId()), item);
            }
            ObjectNode blacklists = node.putObject("blacklists");
            List<Blacklist> blacklistList = blacklistDao.findAll((Specification<Blacklist>) (root, query, cb) -> cb.and(
                    cb.equal(root.get("templateId"), templateId),
                    cb.equal(root.get("status"), 1)
            ));
            for (Blacklist blacklist : blacklistList) {
                ObjectNode item = DPUtil.objectNode();
                item.put("id", blacklist.getId());
                item.put("domain", blacklist.getDomain());
                item.put("regexDomain", regexDomain(blacklist.getDomain()));
                item.put("path", blacklist.getPath());
                item.put("regexPath", regexPath(blacklist.getPath()));
                blacklists.replace(String.valueOf(blacklist.getId()), item);
            }
        }
        if (Arrays.asList("plan").contains(template.getType())) {
            ObjectNode pages = node.putObject("pages");
            List<Page> pageList = pageDao.findAll((Specification<Page>) (root, query, cb) -> cb.and(
                    cb.equal(root.get("templateId"), templateId),
                    cb.equal(root.get("status"), 1)
            ));
            for (Page page : pageList) {
                ObjectNode item = DPUtil.objectNode();
                item.put("id", page.getId());
                item.put("code", page.getCode());
                item.put("name", page.getName());
                item.put("force", DPUtil.parseBoolean(page.getForceMode()));
                item.put("priority", page.getPriority());
                item.put("url", page.getUrl());
                item.put("requestType", DPUtil.empty(page.getRequestType()) ? "GET" : page.getRequestType());
                item.put("requestBody", page.getRequestBody());
                item.put("contentType", DPUtil.empty(page.getContentType()) ? "none" : page.getContentType());
                item.replace("payloadForm", DPUtil.parseJSON(page.getPayloadForm(), j -> DPUtil.objectNode()));
                item.put("fetchMode", DPUtil.empty(page.getFetchMode()) ? "http" : page.getFetchMode());
                item.put("browserWaitUntil", DPUtil.empty(page.getBrowserWaitUntil())
                        ? "networkidle" : page.getBrowserWaitUntil());
                item.put("browserWaitSelector", page.getBrowserWaitSelector());
                item.put("browserTimeout", null == page.getBrowserTimeout() || page.getBrowserTimeout() <= 0
                        ? 30000 : page.getBrowserTimeout());
                item.put("charset", page.getCharset());
                item.put("collection", page.getCollection());
                item.put("bucket", page.getBucket());
                item.put("connectTimeout", page.getConnectTimeout());
                item.put("socketTimeout", page.getSocketTimeout());
                item.put("iterateCount", page.getIterateCount());
                item.put("retryCount", page.getRetryCount());
                item.replace("headers", DPUtil.parseJSON(page.getHeaders(), j -> DPUtil.objectNode()));
                item.put("parser", page.getParser());
                item.put("mapper", page.getMapper());
                pages.replace(page.getCode(), item);
            }
        }
        ObjectNode intercepts = node.putObject("intercepts");
        List<Intercept> interceptList = interceptDao.findAll((Specification<Intercept>) (root, query, cb) -> cb.and(
                cb.equal(root.get("templateId"), templateId),
                cb.equal(root.get("status"), 1)
        ));
        for (Intercept intercept : interceptList) {
            ObjectNode item = DPUtil.objectNode();
            item.put("id", intercept.getId());
            item.put("code", intercept.getCode());
            item.put("name", intercept.getName());
            item.put("charset", intercept.getCharset());
            item.put("collection", intercept.getCollection());
            item.put("parser", intercept.getParser());
            item.put("assistant", intercept.getAssistant());
            item.put("mapper", intercept.getMapper());
            intercepts.replace(String.valueOf(intercept.getId()), item);
        }
        template.setContent(DPUtil.stringify(node));
        template.setPublishedTime(System.currentTimeMillis());
        template.setPublishedUid(rbacService.uid(request));
        templateDao.save(template);
        return nodeService.submit(node);
    }

    public String regexDomain(String domain) {
        domain = domain.replaceAll("\\.", "\\\\.");
        domain = domain.replaceAll("-", "\\\\-");
        domain = domain.replaceAll("\\*", ".*?");
        return "^" + domain + "$";
    }

    public String regexPath(String path) {
        path = path.replaceAll("\\.", "\\\\.");
        path = path.replaceAll("-", "\\\\-");
        path = path.replaceAll("/", "\\\\/");
        path = path.replaceAll("\\?", "\\\\?");
        path = path.replaceAll("\\*", ".*?");
        return "^" + path + "$";
    }

    public Map<String, Object> clear(Map<?, ?> param, HttpServletRequest request) {
        Template template = info(DPUtil.parseInt(param.get("id")));
        if (null == template || 1 != template.getStatus()) {
            return ApiUtil.result(1401, "模板不存在或已禁用", null);
        }
        boolean saved = nodeService.zookeeper().save("/runtime/job/" + template.getId(), null);
        if (!saved) {
            return ApiUtil.result(1501, "清理模板配置失败", template);
        }
        template.setContent("");
        template.setPublishedTime(0L);
        template.setPublishedUid(rbacService.uid(request));
        template = templateDao.save(template);
        return ApiUtil.result(0, null, template);
    }

}
