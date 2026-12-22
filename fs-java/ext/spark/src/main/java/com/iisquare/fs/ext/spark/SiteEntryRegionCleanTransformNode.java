package com.iisquare.fs.ext.spark;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.base.dag.datasource.DatasourceConnectionPools;
import com.iisquare.fs.base.dag.core.DAGTransform;
import com.iisquare.fs.base.dag.core.DAGType;
import org.apache.spark.api.java.function.FlatMapFunction;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Encoders;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.RowFactory;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.StructType;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.iisquare.fs.ext.spark.SiteEntryTransformSupport.*;

/**
 * 按网站名称清洗 fs_site_entry 的地域信息。
 *
 * <p>数据输入为 fs_site_entry，至少包含 id、name。把名称为“地域字典数据源”的
 * 平台数据源配置节点连接到本节点，通过注入的 JDBC 配置读取 fs_dim_region。</p>
 *
 * <p>输出只包含发生地域识别的记录，字段为 id、region_level、province_id、city_id、
 * district_id、updated_time，可直接接入 JDBCSinkNode 的 upsert 模式，以 id 为键更新
 * 地域字段。</p>
 *
 * <p>名称中同时出现多级行政区时，以最具体的唯一行政区和已出现的上级区划消歧；
 * 同名区县缺少上级区划时不做推断。名称中完全没有行政区时，仅对国务院、中共中央、
 * 国家部委等明确的中央机构名称设置 national。</p>
 */
public class SiteEntryRegionCleanTransformNode extends DAGTransform<Dataset<Row>> {

    static final String REGION_DATASOURCE_NAME = "地域字典数据源";
    private static final String REGION_QUERY =
            "SELECT id, name, parent_id, level FROM fs_dim_region WHERE level BETWEEN 0 AND 2";
    static final StructType OUTPUT_SCHEMA = new StructType()
            .add("id", DataTypes.IntegerType, false)
            .add("region_level", DataTypes.StringType, false)
            .add("province_id", DataTypes.IntegerType, true)
            .add("city_id", DataTypes.IntegerType, true)
            .add("district_id", DataTypes.IntegerType, true)
            .add("updated_time", DataTypes.LongType, false);

    private static final Set<String> NATIONAL_PREFIXES = Set.of(
            "中华人民共和国", "国务院", "中共中央", "中国共产党中央委员会", "中央", "全国",
            "国家", "中国政府", "中国",
            "最高人民法院", "最高人民检察院",
            "外交部", "国防部", "教育部", "科学技术部", "工业和信息化部",
            "国家民族事务委员会", "公安部", "国家安全部", "民政部", "司法部", "财政部",
            "人力资源和社会保障部", "自然资源部", "生态环境部", "住房和城乡建设部",
            "交通运输部", "水利部", "农业农村部", "商务部", "文化和旅游部",
            "国家卫生健康委员会", "退役军人事务部", "应急管理部", "审计署",
            "中华全国总工会", "共青团中央", "中华全国妇女联合会"
    );
    private static final Map<String, String> AUTONOMOUS_REGION_SHORT_NAMES = Map.of(
            "内蒙古自治区", "内蒙古",
            "广西壮族自治区", "广西",
            "西藏自治区", "西藏",
            "宁夏回族自治区", "宁夏",
            "新疆维吾尔自治区", "新疆",
            "香港特别行政区", "香港",
            "澳门特别行政区", "澳门"
    );
    private static final List<String> ETHNIC_NAMES = List.of(
            "维吾尔", "柯尔克孜", "乌孜别克", "鄂温克", "鄂伦春", "达斡尔",
            "哈萨克", "塔塔尔", "俄罗斯", "塔吉克", "朝鲜", "蒙古", "锡伯", "撒拉",
            "裕固", "保安", "东乡", "土家", "布依", "哈尼", "景颇", "傈僳", "独龙",
            "基诺", "德昂", "阿昌", "普米", "布朗", "纳西", "拉祜", "仡佬", "仫佬",
            "毛南", "赫哲", "门巴", "珞巴", "回", "藏", "彝", "苗", "侗", "壮",
            "傣", "羌", "白", "瑶", "黎", "畲", "水", "满", "佤", "京", "土"
    );
    private JsonNode datasourceConfig;

    @Override
    public DAGType<Dataset<Row>> outputType() {
        return SparkTypes.DATASET;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        datasourceConfig = DatasourceConnectionPools.findDatasource(
                configs, REGION_DATASOURCE_NAME
        ).deepCopy();
        return true;
    }

    @Override
    public Dataset<Row> process() throws Exception {
        if (null == datasourceConfig) {
            throw new IllegalStateException("网站入口地域清洗节点尚未注入数据源配置");
        }
        List<Dataset<Row>> inputs = inputs(SparkTypes.DATASET);
        if (inputs.size() != 1) {
            throw new IllegalArgumentException("网站入口地域清洗节点需要且只能有一路 fs_site_entry 数据输入");
        }
        Dataset<Row> entries = inputs.get(0);
        EntryIndexes entryIndexes = EntryIndexes.of(entries.schema());
        RegionIndex regionIndex;
        try (DatasourceConnectionPools.JdbcPool pool =
                     DatasourceConnectionPools.jdbc(datasourceConfig)) {
            regionIndex = pool.execute(RegionIndex::load);
        }

        FlatMapFunction<Row, Row> mapper = row -> {
            Integer id = integer(row, entryIndexes.id);
            if (null == id || id <= 0) return Collections.emptyIterator();
            String name = cleanName(string(row, entryIndexes.name));
            if (name.isEmpty()) return Collections.emptyIterator();

            RegionNode region = regionIndex.infer(name);
            Row cleaned;
            long now = System.currentTimeMillis();
            if (null != region) {
                cleaned = RowFactory.create(
                        id, region.regionLevel, region.provinceId, region.cityId,
                        region.districtId, now
                );
            } else if (national(name)) {
                cleaned = RowFactory.create(id, "national", null, null, null, now);
            } else {
                return Collections.emptyIterator();
            }
            return Collections.singletonList(cleaned).iterator();
        };
        return entries.flatMap(mapper, Encoders.row(OUTPUT_SCHEMA));
    }

    private static boolean national(String name) {
        for (String prefix : NATIONAL_PREFIXES) {
            if (name.startsWith(prefix)) return true;
        }
        return false;
    }

    private static final class EntryIndexes implements Serializable {
        private final int id;
        private final int name;

        private EntryIndexes(int id, int name) {
            this.id = id;
            this.name = name;
        }

        private static EntryIndexes of(StructType schema) {
            requireFields(schema, "fs_site_entry", "id", "name");
            return new EntryIndexes(schema.fieldIndex("id"), schema.fieldIndex("name"));
        }
    }

    private static final class RegionIndex implements Serializable {
        private final Map<Integer, RegionNode> nodes;
        private final AliasTrie trie;

        private RegionIndex(Map<Integer, RegionNode> nodes, AliasTrie trie) {
            this.nodes = nodes;
            this.trie = trie;
        }

        private static RegionIndex load(Connection connection) throws SQLException {
            Map<Integer, RawRegion> raw = new LinkedHashMap<>();
            try (PreparedStatement statement = connection.prepareStatement(REGION_QUERY);
                 ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    int id = result.getInt("id");
                    if (result.wasNull()) continue;
                    int parentId = result.getInt("parent_id");
                    if (result.wasNull()) parentId = 0;
                    int level = result.getInt("level");
                    if (result.wasNull()) continue;
                    RawRegion item = new RawRegion(
                            id, cleanName(result.getString("name")), parentId, level
                    );
                    if (null != raw.put(id, item)) {
                        throw new IllegalArgumentException("fs_dim_region.id 重复：" + id);
                    }
                }
            }

            Map<Integer, RegionNode> nodes = new LinkedHashMap<>();
            for (RawRegion item : raw.values()) {
                RegionNode node = resolve(item, raw);
                if (null != node) nodes.put(node.id, node);
            }

            Map<String, Map<Integer, Integer>> aliases = new LinkedHashMap<>();
            for (RegionNode node : nodes.values()) {
                for (Alias alias : aliases(node.name)) {
                    Map<Integer, Integer> targets = aliases.computeIfAbsent(
                            alias.value, key -> new LinkedHashMap<>()
                    );
                    targets.merge(node.id, alias.strength, Math::max);
                }
            }
            AliasTrie trie = new AliasTrie();
            for (Map.Entry<String, Map<Integer, Integer>> entry : aliases.entrySet()) {
                for (Map.Entry<Integer, Integer> target : entry.getValue().entrySet()) {
                    trie.add(entry.getKey(), nodes.get(target.getKey()), target.getValue());
                }
            }
            return new RegionIndex(nodes, trie);
        }

        private static RegionNode resolve(RawRegion item, Map<Integer, RawRegion> raw) {
            if (item.name.isEmpty()) return null;
            if (item.level == 0) {
                return new RegionNode(
                        item.id, item.name, item.parentId, "province",
                        item.id, null, null, 0
                );
            }
            RawRegion parent = raw.get(item.parentId);
            if (null == parent) return null;
            if (item.level == 1 && parent.level == 0) {
                return new RegionNode(
                        item.id, item.name, item.parentId, "city",
                        parent.id, item.id, null, 1
                );
            }
            if (item.level != 2) return null;
            if (parent.level == 1) {
                RawRegion province = raw.get(parent.parentId);
                if (null == province || province.level != 0) return null;
                return new RegionNode(
                        item.id, item.name, item.parentId, "district",
                        province.id, parent.id, item.id, 2
                );
            }
            // 直辖市可能没有中间“市辖区”节点，区县直接挂接在省级节点下。
            if (parent.level == 0) {
                return new RegionNode(
                        item.id, item.name, item.parentId, "district",
                        parent.id, null, item.id, 2
                );
            }
            return null;
        }

        private RegionNode infer(String siteName) {
            Map<Integer, Signal> signals = trie.match(siteName);
            if (signals.isEmpty()) return null;

            int strongest = signals.values().stream()
                    .mapToInt(value -> value.strength)
                    .max().orElse(0);
            List<RegionNode> candidates = new ArrayList<>();
            for (Map.Entry<Integer, Signal> entry : signals.entrySet()) {
                if (entry.getValue().strength == strongest) {
                    RegionNode node = nodes.get(entry.getKey());
                    if (null != node) candidates.add(node);
                }
            }

            int deepest = candidates.stream().mapToInt(node -> node.depth).max().orElse(-1);
            candidates.removeIf(node -> node.depth != deepest);

            int bestContext = -1;
            List<RegionNode> contextual = new ArrayList<>();
            for (RegionNode node : candidates) {
                int context = 0;
                if (null != node.provinceId && node.provinceId != node.id
                        && signals.containsKey(node.provinceId)) {
                    context++;
                }
                if (null != node.cityId && signals.containsKey(node.cityId)) context++;
                if (context > bestContext) {
                    bestContext = context;
                    contextual.clear();
                    contextual.add(node);
                } else if (context == bestContext) {
                    contextual.add(node);
                }
            }
            candidates = contextual;

            int longest = candidates.stream()
                    .mapToInt(node -> signals.get(node.id).length)
                    .max().orElse(0);
            candidates.removeIf(node -> signals.get(node.id).length != longest);
            return candidates.size() == 1 ? candidates.get(0) : null;
        }

        private static List<Alias> aliases(String name) {
            Map<String, Integer> values = new LinkedHashMap<>();
            addAlias(values, name, 3);
            if (AUTONOMOUS_REGION_SHORT_NAMES.containsKey(name)) {
                addAlias(values, AUTONOMOUS_REGION_SHORT_NAMES.get(name), 1);
                return toAliases(values);
            }
            if (name.endsWith("自治区")) {
                addAlias(values, name.substring(0, name.length() - 3), 1);
            } else if (name.endsWith("特别行政区")) {
                addAlias(values, name.substring(0, name.length() - 5), 1);
            } else if (name.endsWith("自治州")) {
                String stem = name.substring(0, name.length() - 3);
                String shortName = withoutEthnicSuffix(stem);
                addAlias(values, shortName, 1);
                if (shortName.length() >= 2) addAlias(values, shortName + "州", 2);
            } else if (name.endsWith("自治县") || name.endsWith("自治旗")) {
                String stem = name.substring(0, name.length() - 3);
                String shortName = withoutEthnicSuffix(stem);
                addAlias(values, shortName, 1);
                if (shortName.length() >= 2) {
                    addAlias(values, shortName + name.substring(name.length() - 1), 2);
                }
            } else if (name.endsWith("省") || name.endsWith("市")
                    || name.endsWith("区") || name.endsWith("县")
                    || name.endsWith("旗") || name.endsWith("盟")
                    || name.endsWith("地区")) {
                String suffix = name.endsWith("地区") ? "地区" : name.substring(name.length() - 1);
                addAlias(values, name.substring(0, name.length() - suffix.length()), 1);
            }
            return toAliases(values);
        }

        private static String withoutEthnicSuffix(String stem) {
            String value = stem;
            while (true) {
                String matched = null;
                for (String ethnic : ETHNIC_NAMES) {
                    for (String suffix : List.of(ethnic + "族", ethnic)) {
                        if (value.endsWith(suffix)
                                && (null == matched || suffix.length() > matched.length())) {
                            matched = suffix;
                        }
                    }
                }
                if (null == matched) return value;
                int remaining = value.length() - matched.length();
                if (remaining == 0) {
                    // 东乡族、鄂温克族等民族名本身也是地名。
                    return matched.endsWith("族")
                            ? matched.substring(0, matched.length() - 1) : matched;
                }
                if (remaining < 2) return value;
                value = value.substring(0, remaining);
            }
        }

        private static void addAlias(Map<String, Integer> values, String value, int strength) {
            if (null == value || value.length() < 2 || value.length() > NAME_MAX_LENGTH) return;
            values.merge(value, strength, Math::max);
        }

        private static List<Alias> toAliases(Map<String, Integer> values) {
            List<Alias> aliases = new ArrayList<>();
            for (Map.Entry<String, Integer> entry : values.entrySet()) {
                aliases.add(new Alias(entry.getKey(), entry.getValue()));
            }
            return aliases;
        }
    }

    private static void requireFields(StructType schema, String table, String... required) {
        Set<String> actual = new HashSet<>();
        Collections.addAll(actual, schema.fieldNames());
        for (String field : required) {
            if (!actual.contains(field)) {
                throw new IllegalArgumentException(table + " 输入缺少字段：" + field);
            }
        }
    }

    private static final class RawRegion implements Serializable {
        private final int id;
        private final String name;
        private final int parentId;
        private final int level;

        private RawRegion(int id, String name, int parentId, int level) {
            this.id = id;
            this.name = name;
            this.parentId = parentId;
            this.level = level;
        }
    }

    private static final class RegionNode implements Serializable {
        private final int id;
        private final String name;
        private final int parentId;
        private final String regionLevel;
        private final Integer provinceId;
        private final Integer cityId;
        private final Integer districtId;
        private final int depth;

        private RegionNode(
                int id, String name, int parentId, String regionLevel,
                Integer provinceId, Integer cityId, Integer districtId, int depth
        ) {
            this.id = id;
            this.name = name;
            this.parentId = parentId;
            this.regionLevel = regionLevel;
            this.provinceId = provinceId;
            this.cityId = cityId;
            this.districtId = districtId;
            this.depth = depth;
        }
    }

    private static final class Alias implements Serializable {
        private final String value;
        private final int strength;

        private Alias(String value, int strength) {
            this.value = value;
            this.strength = strength;
        }
    }

    private static final class Signal implements Serializable {
        private int strength;
        private int length;

        private Signal(int strength, int length) {
            this.strength = strength;
            this.length = length;
        }

        private void merge(int newStrength, int newLength) {
            if (newStrength > strength || (newStrength == strength && newLength > length)) {
                strength = newStrength;
                length = newLength;
            }
        }
    }

    private static final class AliasTarget implements Serializable {
        private final RegionNode node;
        private final int strength;

        private AliasTarget(RegionNode node, int strength) {
            this.node = node;
            this.strength = strength;
        }
    }

    private static final class AliasTrie implements Serializable {
        private final TrieNode root = new TrieNode();

        private void add(String alias, RegionNode node, int strength) {
            TrieNode current = root;
            for (int index = 0; index < alias.length(); index++) {
                char value = alias.charAt(index);
                current = current.children.computeIfAbsent(value, key -> new TrieNode());
            }
            if (null == current.targets) current.targets = new ArrayList<>();
            current.targets.add(new AliasTarget(node, strength));
        }

        private Map<Integer, Signal> match(String value) {
            Map<Integer, Signal> matched = new LinkedHashMap<>();
            for (int start = 0; start < value.length(); start++) {
                TrieNode current = root;
                for (int index = start; index < value.length(); index++) {
                    current = current.children.get(value.charAt(index));
                    if (null == current) break;
                    if (null == current.targets) continue;
                    for (AliasTarget target : current.targets) {
                        int length = index - start + 1;
                        Signal signal = matched.get(target.node.id);
                        if (null == signal) {
                            matched.put(target.node.id, new Signal(target.strength, length));
                        } else {
                            signal.merge(target.strength, length);
                        }
                    }
                }
            }
            return matched;
        }
    }

    private static final class TrieNode implements Serializable {
        private final Map<Character, TrieNode> children = new HashMap<>();
        private List<AliasTarget> targets;
    }
}
