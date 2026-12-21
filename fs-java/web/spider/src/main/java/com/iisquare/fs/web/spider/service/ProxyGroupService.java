package com.iisquare.fs.web.spider.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ValidateUtil;
import com.iisquare.fs.base.jpa.mvc.JPAServiceBase;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import com.iisquare.fs.web.spider.dao.ProxyChannelDao;
import com.iisquare.fs.web.spider.dao.ProxyGroupDao;
import com.iisquare.fs.web.spider.dao.TemplateDao;
import com.iisquare.fs.web.spider.entity.ProxyChannel;
import com.iisquare.fs.web.spider.entity.ProxyGroup;
import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class ProxyGroupService extends JPAServiceBase {

    @Autowired
    ProxyGroupDao groupDao;
    @Autowired
    ProxyChannelDao channelDao;
    @Autowired
    TemplateDao templateDao;
    @Autowired
    ProxyChannelService channelService;
    @Autowired
    DefaultRbacService rbacService;

    @Override
    public Map<String, String> sorts() {
        Map<String, String> sorts = new LinkedHashMap<>();
        sorts.put("id", "desc");
        sorts.put("status", "asc");
        sorts.put("sort", "desc");
        return sorts;
    }

    public Map<Integer, String> status() {
        Map<Integer, String> status = new LinkedHashMap<>();
        status.put(1, "正常");
        status.put(2, "禁用");
        return status;
    }

    public Map<String, String> strategies() {
        Map<String, String> strategies = new LinkedHashMap<>();
        strategies.put("round_robin", "轮询");
        strategies.put("random", "随机");
        strategies.put("least_used", "最少使用");
        return strategies;
    }

    public ProxyGroup info(Integer id) {
        return info(groupDao, id);
    }

    public ObjectNode detail(Integer id) {
        ProxyGroup info = info(id);
        if (null == info) return null;
        ObjectNode node = DPUtil.toJSON(info, ObjectNode.class);
        ArrayNode rows = DPUtil.arrayNode();
        rows.add(node);
        fillChannels(rows);
        return node;
    }

    public ProxyGroup byCode(String code) {
        if (DPUtil.empty(code)) return null;
        List<ProxyGroup> list = groupDao.findAll((Specification<ProxyGroup>) (root, query, cb) ->
                cb.equal(root.get("code"), code.trim()));
        return list.isEmpty() ? null : list.get(0);
    }

    public List<ProxyGroup> all() {
        return groupDao.findAll(Sort.by(Sort.Order.desc("sort"), Sort.Order.desc("id")));
    }

    public List<ProxyChannel> channels(ProxyGroup group) {
        if (null == group) return Collections.emptyList();
        List<Integer> channelIds = normalizeChannelIds(group.getChannelIds());
        if (channelIds.isEmpty()) return Collections.emptyList();
        Map<Integer, ProxyChannel> channelMap = new LinkedHashMap<>();
        for (ProxyChannel channel : channelDao.findAllById(channelIds)) {
            channelMap.put(channel.getId(), channel);
        }
        List<ProxyChannel> result = new ArrayList<>();
        for (Integer channelId : channelIds) {
            ProxyChannel channel = channelMap.get(channelId);
            if (null != channel) result.add(channel);
        }
        return result;
    }

    public List<ProxyChannel> enabledChannels(ProxyGroup group) {
        List<ProxyChannel> result = new ArrayList<>();
        for (ProxyChannel channel : channels(group)) {
            if (Objects.equals(1, channel.getStatus())) result.add(channel);
        }
        return result;
    }

    public ObjectNode search(Map<String, Object> param, Map<?, ?> args) {
        ObjectNode result = search(groupDao, param, (Specification<ProxyGroup>) (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            int id = DPUtil.parseInt(param.get("id"));
            if (id > 0) predicates.add(cb.equal(root.get("id"), id));
            if (!DPUtil.empty(param.get("status"))) {
                predicates.add(cb.equal(root.get("status"), DPUtil.parseInt(param.get("status"))));
            }
            int channelId = DPUtil.parseInt(param.get("channelId"));
            if (channelId > 0) {
                predicates.add(cb.like(
                        cb.concat(cb.concat(",", root.get("channelIds")), ","),
                        "%," + channelId + ",%"));
            }
            String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
            if (!DPUtil.empty(name)) predicates.add(cb.like(root.get("name"), "%" + name + "%"));
            String code = DPUtil.trim(DPUtil.parseString(param.get("code")));
            if (!DPUtil.empty(code)) predicates.add(cb.like(root.get("code"), "%" + code + "%"));
            return cb.and(predicates.toArray(new Predicate[0]));
        }, Sort.by(Sort.Order.desc("sort"), Sort.Order.desc("id")), sorts().keySet());
        JsonNode rows = format(ApiUtil.rows(result));
        if (!DPUtil.empty(args.get("withUserInfo"))) rbacService.fillUserInfo(rows, "createdUid", "updatedUid");
        if (!DPUtil.empty(args.get("withStatusText"))) fillStatus(rows, status());
        fillChannels(rows);
        return result;
    }

    public Map<String, Object> options() {
        List<ProxyGroup> list = groupDao.findAll((Specification<ProxyGroup>) (root, query, cb) ->
                cb.equal(root.get("status"), 1), Sort.by(Sort.Order.desc("sort"), Sort.Order.desc("id")));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ProxyGroup group : list) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", group.getId());
            item.put("name", group.getName());
            item.put("code", group.getCode());
            item.put("protocol", DPUtil.parseString(group.getProtocol()));
            item.put("strategy", group.getStrategy());
            rows.add(item);
        }
        return ApiUtil.result(0, null, rows);
    }

    public Map<String, Object> save(Map<?, ?> param, HttpServletRequest request) {
        int id = ValidateUtil.filterInteger(param.get("id"), 1, null, 0);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        if (DPUtil.empty(name)) return ApiUtil.result(1001, "分组名称不能为空", name);
        String code = DPUtil.trim(DPUtil.parseString(param.get("code"))).toLowerCase(Locale.ROOT);
        if (DPUtil.empty(code) || !code.matches("[a-z0-9][a-z0-9_-]{1,63}")) {
            return ApiUtil.result(1002, "分组标识需为2-64位小写字母、数字、下划线或中划线", code);
        }
        ProxyGroup exists = byCode(code);
        if (null != exists && !Objects.equals(exists.getId(), id)) {
            return ApiUtil.result(1003, "分组标识已存在", code);
        }
        List<Integer> channelIds = normalizeChannelIds(param.get("channelIds"));
        if (channelIds.isEmpty()) return ApiUtil.result(1004, "请至少选择一个代理渠道", null);
        if (channelDao.findAllById(channelIds).size() != channelIds.size()) {
            return ApiUtil.result(1004, "所选代理渠道不存在", null);
        }
        int status = DPUtil.parseInt(param.get("status"));
        if (!status().containsKey(status)) return ApiUtil.result(1005, "状态异常", status);
        String strategy = DPUtil.trim(DPUtil.parseString(param.get("strategy"))).toLowerCase(Locale.ROOT);
        if (DPUtil.empty(strategy)) strategy = "round_robin";
        if (!strategies().containsKey(strategy)) return ApiUtil.result(1006, "调度策略异常", strategy);
        String protocol = DPUtil.trim(DPUtil.parseString(param.get("protocol"))).toLowerCase(Locale.ROOT);
        if (!DPUtil.empty(protocol) && !channelService.protocols().containsKey(protocol)) {
            return ApiUtil.result(1007, "代理协议异常", protocol);
        }
        ProxyGroup info;
        if (id > 0) {
            if (!rbacService.hasPermit(request, "modify")) return ApiUtil.result(9403, null, null);
            info = info(id);
            if (null == info) return ApiUtil.result(404, null, id);
        } else {
            if (!rbacService.hasPermit(request, "add")) return ApiUtil.result(9403, null, null);
            info = new ProxyGroup();
        }
        info.setName(name);
        info.setCode(code);
        info.setChannelIds(joinChannelIds(channelIds));
        info.setProtocol(protocol);
        info.setRegion(DPUtil.parseString(param.get("region")));
        info.setStrategy(strategy);
        info.setBatchSize(atLeastOne(param.get("batchSize"), 1));
        info.setLeaseSeconds(atLeastOne(param.get("leaseSeconds"), 300));
        info.setStickySeconds(atLeastOne(param.get("stickySeconds"), 1800));
        info.setMaxUses(atLeastOne(param.get("maxUses"), 100));
        info.setConcurrency(nonNegative(param.get("concurrency"), 0));
        info.setConnectTimeout(atLeastOne(param.get("connectTimeout"), 10000));
        info.setSocketTimeout(atLeastOne(param.get("socketTimeout"), 30000));
        info.setFailureThreshold(atLeastOne(param.get("failureThreshold"), 3));
        info.setAccessKey(DPUtil.trim(DPUtil.parseString(param.get("accessKey"))));
        info.setSort(DPUtil.parseInt(param.get("sort")));
        info.setStatus(status);
        info.setDescription(DPUtil.parseString(param.get("description")));
        info = save(groupDao, info, rbacService.uid(request));
        return ApiUtil.result(0, null, detail(info.getId()));
    }

    public JsonNode format(JsonNode rows) {
        return rows;
    }

    public JsonNode fillInfo(JsonNode rows, String... properties) {
        return fillInfo(groupDao, rows, properties);
    }

    private void fillChannels(JsonNode rows) {
        if (null == rows || !rows.isArray() || rows.isEmpty()) return;
        Map<Integer, List<Integer>> idsByGroup = new LinkedHashMap<>();
        Set<Integer> allChannelIds = new LinkedHashSet<>();
        for (JsonNode row : rows) {
            int groupId = row.at("/id").asInt(0);
            if (groupId < 1) continue;
            List<Integer> channelIds = normalizeChannelIds(row.at("/channelIds").asText(""));
            idsByGroup.put(groupId, channelIds);
            allChannelIds.addAll(channelIds);
        }
        if (idsByGroup.isEmpty()) return;
        Map<Integer, ProxyChannel> channelMap = new LinkedHashMap<>();
        if (!allChannelIds.isEmpty()) {
            for (ProxyChannel channel : channelDao.findAllById(allChannelIds)) {
                channelMap.put(channel.getId(), channel);
            }
        }
        Map<Integer, String> statuses = status();
        Map<String, String> adapters = channelService.adapters();
        for (JsonNode row : rows) {
            ObjectNode node = (ObjectNode) row;
            int groupId = node.at("/id").asInt(0);
            ArrayNode channelIds = node.putArray("channelIds");
            ArrayNode channels = node.putArray("channels");
            List<String> names = new ArrayList<>();
            for (Integer channelId : idsByGroup.getOrDefault(groupId, Collections.emptyList())) {
                ProxyChannel channel = channelMap.get(channelId);
                if (null == channel) continue;
                channelIds.add(channelId);
                names.add(channel.getName());
                ObjectNode item = channels.addObject();
                item.put("id", channel.getId());
                item.put("name", channel.getName());
                item.put("adapter", channel.getAdapter());
                item.put("adapterText", adapters.getOrDefault(channel.getAdapter(), channel.getAdapter()));
                item.put("protocol", channel.getProtocol());
                item.put("status", channel.getStatus());
                item.put("statusText", statuses.getOrDefault(channel.getStatus(), "未知"));
            }
            node.put("channelNames", String.join("、", names));
        }
    }

    public Map<String, Object> remove(List<Integer> ids) {
        if (null == ids || ids.isEmpty()) return ApiUtil.result(0, null, 0);
        long references = templateDao.count((Specification<com.iisquare.fs.web.spider.entity.Template>)
                (root, query, cb) -> root.get("proxyGroupId").in(ids));
        if (references > 0) {
            return ApiUtil.result(1403, "代理分组已被模板引用，请先调整模板配置", references);
        }
        return remove(groupDao, ids);
    }

    private List<Integer> normalizeChannelIds(Object value) {
        Set<Integer> result = new LinkedHashSet<>();
        List<Integer> parsed = DPUtil.parseIntList(value);
        if (null != parsed) {
            for (Integer channelId : parsed) {
                if (null != channelId && channelId > 0) result.add(channelId);
            }
        }
        return new ArrayList<>(result);
    }

    private String joinChannelIds(List<Integer> channelIds) {
        return String.join(",", channelIds.stream().map(String::valueOf).toList());
    }

    private int atLeastOne(Object value, int defaultValue) {
        int number = DPUtil.parseInt(value);
        return number > 0 ? number : defaultValue;
    }

    private int nonNegative(Object value, int defaultValue) {
        int number = DPUtil.parseInt(value);
        return number >= 0 ? number : defaultValue;
    }

}
