package com.iisquare.fs.web.bi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ValidateUtil;
import com.iisquare.fs.base.web.mvc.ServiceBase;
import com.iisquare.fs.web.bi.dao.ClusterDao;
import com.iisquare.fs.web.bi.dao.DiagramDao;
import com.iisquare.fs.web.bi.entity.Cluster;
import com.iisquare.fs.web.bi.entity.Diagram;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;

@Service
public class DiagramService extends ServiceBase {

    @Autowired
    DiagramDao diagramDao;
    @Autowired
    ClusterDao clusterDao;
    @Autowired
    DefaultRbacService rbacService;

    public Map<?, ?> search(Map<?, ?> param, Map<?, ?> config) {
        Map<String, Object> result = new LinkedHashMap<>();
        int page = ValidateUtil.filterInteger(param.get("page"), true, 1, null, 1);
        int pageSize = ValidateUtil.filterInteger(param.get("pageSize"), true, 1, 500, 15);
        Page<Diagram> data = diagramDao.findAll((Specification<Diagram>) (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.notEqual(root.get("status"), -1));
            String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
            if(!DPUtil.empty(name)) {
                predicates.add(cb.like(root.get("name"), "%" + name + "%"));
            }
            String engine = DPUtil.trim(DPUtil.parseString(param.get("engine")));
            if(!DPUtil.empty(engine)) {
                predicates.add(cb.equal(root.get("engine"), engine));
            }
            String model = DPUtil.trim(DPUtil.parseString(param.get("model")));
            if(!DPUtil.empty(model)) {
                predicates.add(cb.equal(root.get("model"), model));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }, PageRequest.of(page - 1, pageSize, Sort.by(new Sort.Order(Sort.Direction.DESC, "sort"), new Sort.Order(Sort.Direction.DESC, "id"))));
        List<?> rows = data.getContent();
        if(!DPUtil.empty(config.get("withUserInfo"))) {
            rbacService.fillUserInfo(rows, "createdUid", "updatedUid");
        }
        if(!DPUtil.empty(config.get("withStatusText"))) {
            DPUtil.fillValues(rows, new String[]{"status"}, new String[]{"statusText"}, status("full"));
        }
        if(!DPUtil.empty(config.get("withEngineText"))) {
            DPUtil.fillValues(rows, new String[]{"engine"}, new String[]{"engineText"}, engines());
        }
        if(!DPUtil.empty(config.get("withModelText"))) {
            DPUtil.fillValues(rows, new String[]{"model"}, new String[]{"modelText"}, models());
        }
        if(!DPUtil.empty(config.get("withClusterName"))) {
            fillClusterName(rows);
        }
        result.put("page", page);
        result.put("pageSize", pageSize);
        result.put("total", data.getTotalElements());
        result.put("rows", rows);
        return result;
    }

    public Map<?, ?> status(String level) {
        Map<Integer, String> status = new LinkedHashMap<>();
        status.put(1, "启用");
        status.put(2, "禁用");
        switch (level) {
            case "default":
                break;
            case "full":
                status.put(-1, "已删除");
                break;
            default:
                return null;
        }
        return status;
    }

    public Map<?, ?> engines() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("spark", "Apache Spark");
        types.put("flink", "Apache Flink");
        return types;
    }

    public Map<?, ?> models() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("batch", "批量处理");
        types.put("stream", "流式计算");
        return types;
    }

    public void fillClusterName(List<?> rows) {
        JsonNode json = DPUtil.toJSON(rows, ArrayNode.class);
        Set<Integer> ids = DPUtil.values(json, Integer.class, "clusterId");
        if (ids.isEmpty()) return;
        Map<Integer, String> map = new LinkedHashMap<>();
        for (Cluster item : clusterDao.findAllById(ids)) {
            map.put(item.getId(), item.getName());
        }
        DPUtil.fillValues(rows, new String[]{"clusterId"}, new String[]{"clusterIdName"}, map);
    }

    public Diagram info(Integer id) {
        if(null == id || id < 1) return null;
        Optional<Diagram> info = diagramDao.findById(id);
        return info.isPresent() ? info.get() : null;
    }

    public Map<String, Object> save(Map<?, ?> param, HttpServletRequest request) {
        int id = ValidateUtil.filterInteger(param.get("id"), 1, null, 0);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        String engine = DPUtil.parseString(param.get("engine"));
        String model = DPUtil.parseString(param.get("model"));
        int sort = DPUtil.parseInt(param.get("sort"));
        int status = DPUtil.parseInt(param.get("status"));
        String content = DPUtil.stringify(param.get("content"));
        String description = DPUtil.parseString(param.get("description"));
        if(param.containsKey("name") || id < 1) {
            if(DPUtil.empty(name)) return ApiUtil.result(1001, "名称异常", name);
        }
        if(param.containsKey("engine")) {
            if(!engines().containsKey(engine)) return ApiUtil.result(1002, "计算引擎参数异常", engine);
        }
        int resourceAmount = Math.max(0, DPUtil.parseInt(param.get("resourceAmount")));
        if(param.containsKey("model")) {
            if(!models().containsKey(model)) return ApiUtil.result(1003, "处理模式参数异常", model);
        }
        if(param.containsKey("status")) {
            if(!status("default").containsKey(status)) return ApiUtil.result(1004, "状态参数异常", status);
        }
        Diagram info;
        if(id > 0) {
            if(!rbacService.hasPermit(request, "modify")) return ApiUtil.result(9403, null, null);
            info = info(id);
            if(null == info) return ApiUtil.result(404, null, id);
        } else {
            if(!rbacService.hasPermit(request, "add")) return ApiUtil.result(9403, null, null);
            info = new Diagram();
        }
        if(param.containsKey("name") || null == info.getId()) info.setName(name);
        if(param.containsKey("engine") || null == info.getId()) info.setEngine(engine);
        if(param.containsKey("model") || null == info.getId()) info.setModel(model);
        if(param.containsKey("clusterId") || null == info.getId()) info.setClusterId(DPUtil.parseInt(param.get("clusterId")));
        if(param.containsKey("resourceAmount") || null == info.getId()) info.setResourceAmount(resourceAmount);
        if(param.containsKey("content") || null == info.getId()) info.setContent(content);
        if(param.containsKey("expression") || null == info.getId()) info.setExpression(DPUtil.trim(DPUtil.parseString(param.get("expression"))));
        if(param.containsKey("schedule") || null == info.getId()) info.setSchedule(DPUtil.parseBoolean(param.get("schedule")) ? 1 : 0);
        if(param.containsKey("notify") || null == info.getId()) info.setNotify(DPUtil.stringify(param.get("notify")));
        if(param.containsKey("autoRecover") || null == info.getId()) info.setAutoRecover(DPUtil.parseBoolean(param.get("autoRecover")) ? 1 : 0);
        if(param.containsKey("maxRetry") || null == info.getId()) info.setMaxRetry(DPUtil.parseInt(param.get("maxRetry")));
        if(param.containsKey("checkpointEnabled") || null == info.getId()) {
            info.setCheckpointEnabled(DPUtil.parseBoolean(param.get("checkpointEnabled")) ? 1 : 0);
        }
        if(param.containsKey("checkpointMode") || null == info.getId()) {
            String mode = DPUtil.trim(DPUtil.parseString(param.get("checkpointMode")))
                    .toUpperCase(Locale.ROOT);
            if (DPUtil.empty(mode)) mode = "EXACTLY_ONCE";
            if (!Arrays.asList("EXACTLY_ONCE", "AT_LEAST_ONCE").contains(mode)) {
                return ApiUtil.result(1006, "检查点语义参数异常", mode);
            }
            info.setCheckpointMode(mode);
        }
        if(param.containsKey("checkpointPath") || null == info.getId()) {
            info.setCheckpointPath(DPUtil.trim(DPUtil.parseString(param.get("checkpointPath"))));
        }
        if(param.containsKey("checkpointInterval") || null == info.getId()) {
            int interval = Math.max(0, DPUtil.parseInt(param.get("checkpointInterval")));
            info.setCheckpointInterval(interval);
        }
        if(param.containsKey("checkpointTimeout") || null == info.getId()) {
            info.setCheckpointTimeout(Math.max(0, DPUtil.parseInt(param.get("checkpointTimeout"))));
        }
        if(param.containsKey("checkpointMinPause") || null == info.getId()) {
            info.setCheckpointMinPause(Math.max(0, DPUtil.parseInt(param.get("checkpointMinPause"))));
        }
        if(param.containsKey("checkpointMaxConcurrent") || null == info.getId()) {
            info.setCheckpointMaxConcurrent(Math.max(1, DPUtil.parseInt(param.get("checkpointMaxConcurrent"))));
        }
        if(param.containsKey("checkpointTolerableFailures") || null == info.getId()) {
            info.setCheckpointTolerableFailures(
                    Math.max(0, DPUtil.parseInt(param.get("checkpointTolerableFailures"))));
        }
        if(param.containsKey("checkpointRetention") || null == info.getId()) {
            String retention = DPUtil.trim(DPUtil.parseString(param.get("checkpointRetention")))
                    .toUpperCase(Locale.ROOT);
            if (!DPUtil.empty(retention)
                    && !Arrays.asList("RETAIN_ON_CANCELLATION", "DELETE_ON_CANCELLATION",
                    "NO_EXTERNALIZED_CHECKPOINTS").contains(retention)) {
                return ApiUtil.result(1005, "检查点保留策略参数异常", retention);
            }
            info.setCheckpointRetention(retention);
        }
        if(param.containsKey("checkpointUnaligned") || null == info.getId()) {
            info.setCheckpointUnaligned(DPUtil.parseBoolean(param.get("checkpointUnaligned")) ? 1 : 0);
        }
        if(param.containsKey("checkpointMaxRetained") || null == info.getId()) {
            info.setCheckpointMaxRetained(Math.max(1, DPUtil.parseInt(param.get("checkpointMaxRetained"))));
        }
        if(param.containsKey("checkpointIntervalDuringBacklog") || null == info.getId()) {
            info.setCheckpointIntervalDuringBacklog(
                    Math.max(0, DPUtil.parseInt(param.get("checkpointIntervalDuringBacklog"))));
        }
        if(param.containsKey("description") || null == info.getId()) info.setDescription(description);
        if(param.containsKey("sort") || null == info.getId()) info.setSort(sort);
        if(param.containsKey("status") || null == info.getId()) info.setStatus(status);
        int uid = rbacService.uid(request);
        long time = System.currentTimeMillis();
        info.setUpdatedTime(time);
        info.setUpdatedUid(uid);
        if(null == info.getId()) {
            info.setCreatedTime(time);
            info.setCreatedUid(uid);
        }
        info = diagramDao.save(info);
        return ApiUtil.result(0, null, info);

    }

    public Map<String, Object> delete(List<Integer> ids, int uid) {
        if (null == ids || ids.size() < 1) return ApiUtil.result(0, null, 0);
        try {
            List<Diagram> list = diagramDao.findAllById(ids);
            long time = System.currentTimeMillis();
            for (Diagram item : list) {
                item.setStatus(-1);
                item.setUpdatedTime(time);
                item.setUpdatedUid(uid);
            }
            diagramDao.saveAll(list);
            return ApiUtil.result(0, null, list.size());
        } catch (Exception e) {
            return ApiUtil.result(1500, "删除图表失败", e.getMessage());
        }
    }

}
