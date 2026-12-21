package com.iisquare.fs.web.member.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.base.core.util.ApiUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.core.util.ValidateUtil;
import com.iisquare.fs.base.jpa.mvc.JPAServiceBase;
import com.iisquare.fs.base.jpa.util.JPAUtil;
import com.iisquare.fs.web.member.dao.DictionaryDao;
import com.iisquare.fs.web.member.entity.Dictionary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;

@Service
public class DictionaryService extends JPAServiceBase {

    @Autowired
    DictionaryDao dictionaryDao;
    @Autowired
    UserService userService;
    @Autowired
    RbacService rbacService;

    @Override
    public Map<String, String> sorts() {
        Map<String, String> sorts = new LinkedHashMap<>();
        sorts.put("id", "asc");
        sorts.put("name", "asc");
        sorts.put("pinyin", "asc");
        sorts.put("status", "asc");
        sorts.put("sort", "desc");
        return sorts;
    }

    public Map<?, ?> status() {
        Map<Integer, String> status = new LinkedHashMap<>();
        status.put(1, "启用");
        status.put(2, "禁用");
        return status;
    }

    public Dictionary info(Integer id) {
        return info(dictionaryDao, id);
    }

    public Map<String, Object> save(Map<?, ?> param, HttpServletRequest request) {
        int id = ValidateUtil.filterInteger(param.get("id"), 1, null, 0);
        String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
        if(DPUtil.empty(name)) return ApiUtil.result(1001, "名称异常", name);
        int status = DPUtil.parseInt(param.get("status"));
        if(!status().containsKey(status)) return ApiUtil.result(1002, "状态异常", status);
        Dictionary info;
        if(id > 0) {
            if(!rbacService.hasPermit(request, "modify")) return ApiUtil.result(9403, null, null);
            info = info(id);
            if(null == info) return ApiUtil.result(404, null, id);
        } else {
            if(!rbacService.hasPermit(request, "add")) return ApiUtil.result(9403, null, null);
            info = new Dictionary();
        }
        info.setName(name);
        info.setPinyin(DPUtil.trim(DPUtil.parseString(param.get("pinyin"))));
        info.setAncestorId(DPUtil.parseInt(param.get("ancestorId")));
        info.setParentId(DPUtil.parseInt(param.get("parentId")));
        info.setContent(DPUtil.trim(DPUtil.parseString(param.get("content"))));
        info.setLeaf(DPUtil.parseBoolean(param.get("leaf")) ? 1 : 0);
        info.setSort(DPUtil.parseInt(param.get("sort")));
        info.setStatus(status);
        info.setDescription(DPUtil.parseString(param.get("description")));
        info = save(dictionaryDao, info, rbacService.uid(request));
        return ApiUtil.result(0, null, info);
    }

    public JsonNode fillInfo(JsonNode rows, String ...properties) {
        return fillInfo(dictionaryDao, rows, properties);
    }

    public ArrayNode formatOptions(ArrayNode list) {
        ArrayNode result = DPUtil.arrayNode();
        for (JsonNode dictionary : list) {
            String name = dictionary.at("/name").asText();
            String content = dictionary.at("/content").asText();
            if (DPUtil.empty(content)) {
                content = String.valueOf(dictionary.at("/id").asInt());
            }
            ObjectNode node = result.addObject();
            node.replace("id", dictionary.at("/id"));
            node.replace("parentId", dictionary.at("/parentId"));
            node.put("label", name);
            node.put("value", content);
            node.replace("leaf", dictionary.at("/leaf"));
            JsonNode children = dictionary.at("/children");
            if (!children.isArray() || children.isEmpty()) continue;
            node.replace("children", formatOptions((ArrayNode) children));
        }
        return result;
    }

    public ArrayNode options(Map<?, ?> param) {
        ArrayNode result = DPUtil.arrayNode();
        String dictionary = DPUtil.parseString(param.get("dictionary"));
        Dictionary ancestor = dictionaryDao.findOne((Specification<Dictionary>) (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("ancestorId"), 0));
            predicates.add(cb.equal(root.get("content"), dictionary));
            return cb.and(predicates.toArray(new Predicate[0]));
        }).orElse(null);
        if (null == ancestor || 1 != ancestor.getStatus()) return result;
        String keyword = DPUtil.trim(DPUtil.parseString(param.get("keyword")));
        if (!DPUtil.empty(keyword)) {
            return searchOptions(ancestor, keyword, param);
        }
        String parentId = DPUtil.parseString(param.get("parentId")); // 若非空，则为级联选择中的单一层级
        ArrayNode tree = tree(DPUtil.buildMap(
                "ancestorId", ancestor.getId(), "parentId", parentId, "status", 1, "sort", param.get("sort")
        ), DPUtil.buildMap());
        result = formatOptions(tree);
        return result;
    }

    /**
     * 级联选择器的远程检索。返回命中节点及其完整祖先链，由前端按树形路径展示和选择。
     * 搜索结果与逐级浏览保持相同范围：同一启用字典、启用节点、同一祖先关系。
     */
    private ArrayNode searchOptions(Dictionary ancestor, String keyword, Map<?, ?> param) {
        int limit = Math.min(100, Math.max(1, DPUtil.parseInt(param.get("limit"), 50)));
        String like = "%" + keyword.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_") + "%";
        Sort sort = Sort.by(Sort.Order.desc("sort"), Sort.Order.asc("pinyin"), Sort.Order.asc("id"));
        List<Dictionary> matches = dictionaryDao.findAll((Specification<Dictionary>) (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("ancestorId"), ancestor.getId()));
            predicates.add(cb.equal(root.get("status"), 1));
            predicates.add(cb.or(
                    cb.like(cb.lower(root.<String>get("name")), like, '\\'),
                    cb.like(cb.lower(root.<String>get("pinyin")), like, '\\'),
                    cb.like(cb.lower(root.<String>get("content")), like, '\\')
            ));
            return cb.and(predicates.toArray(new Predicate[0]));
        }, PageRequest.of(0, limit, sort)).getContent();
        if (matches.isEmpty()) return DPUtil.arrayNode();

        Map<Integer, Dictionary> ancestorMap = loadAncestorDictionary(matches);
        ArrayNode result = DPUtil.arrayNode();
        for (Dictionary match : matches) {
            List<Dictionary> path = resolveEnabledPath(match, ancestor.getId(), ancestorMap);
            if (null == path) continue;
            ObjectNode node = formatOption(match);
            ArrayNode ancestors = node.putArray("ancestors");
            for (Dictionary item : path) {
                ancestors.add(formatOption(item));
            }
            result.add(node);
        }
        return result;
    }

    private Map<Integer, Dictionary> loadAncestorDictionary(List<Dictionary> matches) {
        Map<Integer, Dictionary> result = new HashMap<>();
        Set<Integer> pending = new LinkedHashSet<>();
        for (Dictionary item : matches) {
            if (null != item.getParentId() && item.getParentId() > 0) pending.add(item.getParentId());
        }
        while (!pending.isEmpty()) {
            Set<Integer> next = new LinkedHashSet<>();
            for (Dictionary item : dictionaryDao.findAllById(pending)) {
                if (result.putIfAbsent(item.getId(), item) != null) continue;
                Integer parentId = item.getParentId();
                if (null != parentId && parentId > 0 && !result.containsKey(parentId)) next.add(parentId);
            }
            pending = next;
        }
        return result;
    }

    /**
     * 只返回可从根级逐级访问到的节点，避免越权穿透到禁用或已断链的父级。
     */
    private List<Dictionary> resolveEnabledPath(
            Dictionary item, Integer ancestorId, Map<Integer, Dictionary> ancestorMap) {
        List<Dictionary> path = new ArrayList<>();
        Set<Integer> visited = new HashSet<>();
        Integer parentId = item.getParentId();
        while (null != parentId && parentId > 0) {
            if (!visited.add(parentId)) return null;
            Dictionary parent = ancestorMap.get(parentId);
            if (null == parent || !Objects.equals(parent.getAncestorId(), ancestorId)
                    || !Objects.equals(parent.getStatus(), 1)) {
                return null;
            }
            path.add(parent);
            parentId = parent.getParentId();
        }
        if (null != parentId && parentId < 0) return null;
        Collections.reverse(path);
        return path;
    }

    private ObjectNode formatOption(Dictionary dictionary) {
        ObjectNode node = DPUtil.objectNode();
        String content = dictionary.getContent();
        if (DPUtil.empty(content)) content = String.valueOf(dictionary.getId());
        node.put("id", dictionary.getId());
        node.put("parentId", dictionary.getParentId());
        node.put("label", dictionary.getName());
        node.put("value", content);
        node.put("leaf", Objects.equals(dictionary.getLeaf(), 1));
        return node;
    }

    public ArrayNode tree(Map<?, ?> param, Map<?, ?> args) {
        Sort sort = JPAUtil.sort(DPUtil.parseString(param.get("sort")), Arrays.asList("id", "name", "pinyin", "sort"));
        if (null == sort) sort = Sort.by(Sort.Order.desc("sort"), Sort.Order.asc("pinyin"), Sort.Order.asc("id"));
        boolean lazy = DPUtil.parseBoolean(param.get("lazy"));
        String parentIdValue = DPUtil.parseString(param.get("parentId"));
        int parentId = DPUtil.parseInt(parentIdValue);
        List<Dictionary> list = dictionaryDao.findAll((Specification<Dictionary>) (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            int ancestorId = DPUtil.parseInt(param.get("ancestorId"));
            // 为空时为所有字典列表，非空时为单个字典的所有字典项
            predicates.add(cb.equal(root.get("ancestorId"), ancestorId));
            // 异步加载始终限定当前父级；未传 parentId 时默认加载根级
            if (lazy || !DPUtil.empty(parentIdValue)) {
                predicates.add(cb.equal(root.get("parentId"), parentId));
            }
            int status = DPUtil.parseInt(param.get("status"));
            if(!"".equals(DPUtil.parseString(param.get("status")))) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }, sort);
        ArrayNode data = DPUtil.toJSON(list, ArrayNode.class);
        format(data);
        if(!DPUtil.empty(args.get("withUserInfo"))) {
            userService.fillInfo(data, "createdUid", "updatedUid");
        }
        if(!DPUtil.empty(args.get("withStatusText"))) {
            fillStatus(data, status());
        }
        if (lazy) {
            // 异步模式只返回当前层级，由前端展开时继续请求子级
            for (JsonNode item : data) {
                ((ObjectNode) item).put("hasChildren", !item.at("/leaf").asBoolean());
            }
            return data;
        }
        return DPUtil.formatRelation(data, "parentId", parentId, "id", "children");
    }

    public ObjectNode search(Map<String, Object> param, Map<?, ?> args) {
        Sort sort = Sort.by(Sort.Order.desc("sort"), Sort.Order.asc("pinyin"), Sort.Order.asc("id"));
        ObjectNode result = search(dictionaryDao, param, (Specification<Dictionary>) (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            int id = DPUtil.parseInt(param.get("id"));
            if (id > 0) predicates.add(cb.equal(root.get("id"), id));
            int status = DPUtil.parseInt(param.get("status"));
            if (!"".equals(DPUtil.parseString(param.get("status")))) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            String name = DPUtil.trim(DPUtil.parseString(param.get("name")));
            if (!DPUtil.empty(name)) {
                predicates.add(cb.like(root.get("name"), "%" + name + "%"));
            }
            int ancestorId = DPUtil.parseInt(param.get("ancestorId"));
            // 为空时为所有字典列表，非空时为单个字典的所有字典项
            predicates.add(cb.equal(root.get("ancestorId"), ancestorId));
            int parentId = DPUtil.parseInt(param.get("parentId"));
            if (!"".equals(DPUtil.parseString(param.get("parentId")))) {
                predicates.add(cb.equal(root.get("parentId"), parentId));
            }
            String content = DPUtil.trim(DPUtil.parseString(param.get("content")));
            if (!DPUtil.empty(content)) {
                predicates.add(cb.equal(root.get("content"), content));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }, sort, sorts().keySet());
        JsonNode rows = format(ApiUtil.rows(result));
        if(!DPUtil.empty(args.get("withUserInfo"))) {
            userService.fillInfo(rows, "createdUid", "updatedUid");
        }
        if(!DPUtil.empty(args.get("withStatusText"))) {
            fillStatus(rows, status());
        }
        if(!DPUtil.empty(args.get("withParentInfo"))) {
            this.fillInfo(rows, "ancestorId", "parentId");
        }
        return result;
    }

    public JsonNode format(JsonNode rows) {
        for (JsonNode row : rows) {
            ObjectNode node = (ObjectNode) row;
            int leaf = node.at("/leaf").asInt(0);
            node.put("leaf", 1 == leaf);
        }
        return rows;
    }

    public Map<String, Object> remove(List<Integer> ids) {
        return remove(dictionaryDao, ids);
    }

}
