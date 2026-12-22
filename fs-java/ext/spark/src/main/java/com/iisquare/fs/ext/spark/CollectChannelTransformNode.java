package com.iisquare.fs.ext.spark;

import com.fasterxml.jackson.databind.JsonNode;
import com.iisquare.fs.app.spark.core.SparkTypes;
import com.iisquare.fs.base.dag.core.DAGTransform;
import com.iisquare.fs.base.dag.core.DAGType;
import org.apache.spark.api.java.function.FlatMapFunction;
import org.apache.spark.api.java.function.MapFunction;
import org.apache.spark.api.java.function.MapGroupsFunction;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Encoders;
import org.apache.spark.sql.KeyValueGroupedDataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.types.StructType;
import org.apache.spark.sql.types.StructField;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static com.iisquare.fs.ext.spark.SiteEntryTransformSupport.*;

/**
 * 将采集渠道转换为非政府网站入口。
 *
 * <p>政府官网由 {@link OfficialSiteCleanTransformNode} 独立处理，本节点明确排除
 * channel_type=1。输入至少包含 id、channel_name、official_url、domain、
 * channel_type、status；channel_url、belong 可选。</p>
 *
 * <p>全部地址解析、分类映射、去重与聚合均在 Java map / mapGroups 中完成，
 * 不使用 Spark SQL 表达式或 SQL UDF。输出可直接交给通用 JDBC Sink 写入
 * fs_site_entry。</p>
 *
 * 参控数据：https://www.cac.gov.cn/2026-10/23/c_1794509036894710.htm
 */
public class CollectChannelTransformNode extends DAGTransform<Dataset<Row>> {

    private static final List<String> REQUIRED_COLUMNS = List.of(
            "id", "channel_name", "official_url", "domain", "channel_type", "status"
    );
    private static final Set<String> PROVINCE_LEVEL_REGIONS = Set.of(
            "北京", "天津", "上海", "重庆", "河北", "山西", "辽宁", "吉林", "黑龙江",
            "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南",
            "广东", "海南", "四川", "贵州", "云南", "陕西", "甘肃", "青海", "台湾",
            "内蒙古", "广西", "西藏", "宁夏", "新疆", "香港", "澳门"
    );
    private static final Pattern BELOW_CITY_OFFICIAL_MEDIA = Pattern.compile(
            "(?:自治县|自治旗|县|旗|村|林区|矿区|新区|开发区|高新区|风景名胜区|旅游区"
                    + "|街道|社区|村民委员会|居民委员会"
                    + "|(?:区|乡|镇)(?:人民政府|融媒体中心|新闻网|广播电视台|电视台|数字报|电子报|发布))"
    );

    @Override
    public DAGType<Dataset<Row>> outputType() {
        return SparkTypes.DATASET;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        return super.configure(configs);
    }

    @Override
    public Dataset<Row> process() {
        Dataset<Row> input = input(SparkTypes.DATASET);
        ChannelIndexes indexes = ChannelIndexes.of(input.schema());
        FlatMapFunction<Row, Candidate> mapper = row -> {
            Candidate candidate = map(row, indexes);
            return null == candidate
                    ? Collections.emptyIterator()
                    : Collections.singletonList(candidate).iterator();
        };
        Dataset<Candidate> candidates = input.flatMap(mapper, Encoders.bean(Candidate.class));
        MapFunction<Candidate, String> keyMapper = SiteEntryTransformSupport::groupKey;
        KeyValueGroupedDataset<String, Candidate> grouped = candidates.groupByKey(
                keyMapper, Encoders.STRING()
        );
        MapGroupsFunction<String, Candidate, Row> aggregator =
                (key, values) -> aggregate(values, false);
        return grouped.mapGroups(
                aggregator,
                Encoders.row(SITE_ENTRY_OUTPUT_SCHEMA)
        );
    }

    private static Candidate map(Row row, ChannelIndexes indexes) {
        Integer channelType = integer(row, indexes.channelType);
        if (Integer.valueOf(1).equals(channelType)) return null;

        String name = cleanName(string(row, indexes.channelName));
        String belong = cleanName(string(row, indexes.belong));
        String channelUrl = normalizeUrl(string(row, indexes.channelUrl));
        String officialUrl = normalizeUrl(string(row, indexes.officialUrl));
        String officialHost = urlHost(officialUrl);
        String channelHost = urlHost(channelUrl);
        boolean officialValid = validUrl(officialUrl, officialHost);
        boolean channelValid = validUrl(channelUrl, channelHost);
        String domain;
        if (officialValid) {
            domain = officialHost;
        } else if (channelValid) {
            domain = channelHost;
        } else {
            return null;
        }

        String path = entryPath(officialValid ? officialUrl : channelUrl);
        String supplementary = "";
        if (officialValid && channelValid && channelHost.equals(domain)
                && !urlKey(channelUrl).equals(urlKey(officialUrl))) {
            supplementary = channelUrl;
        }
        String urls = officialValid
                ? joinUrls(officialUrl, supplementary)
                : joinUrls(channelUrl);
        String safeName = name.isEmpty() ? domain : name;
        if (domain.isEmpty() || domain.length() > DOMAIN_MAX_LENGTH
                || path.isEmpty() || path.length() > PATH_MAX_LENGTH
                || safeName.length() > NAME_MAX_LENGTH
                || urls.isEmpty()) {
            return null;
        }

        Candidate candidate = new Candidate();
        Long sourceId = longValue(row, indexes.id);
        candidate.setSourceId(null == sourceId ? stableId(urls) : sourceId);
        candidate.setName(safeName);
        candidate.setDomain(domain);
        candidate.setPath(path);
        candidate.setUrls(urls);
        candidate.setCategory(category(channelType));
        candidate.setDescription(belong);
        candidate.setCategoryRank(null == channelType ? 99 : channelType);
        boolean enabled = Integer.valueOf(1).equals(integer(row, indexes.status));
        if (Integer.valueOf(2).equals(channelType) && !officialMediaEligible(name, belong)) {
            enabled = false;
        }
        candidate.setEnabledRank(enabled ? 0 : 1);
        return candidate;
    }

    private static boolean officialMediaEligible(String name, String belong) {
        if (belong.contains("中央") || name.contains("中央")) return true;
        boolean provinceLevel = PROVINCE_LEVEL_REGIONS.stream().anyMatch(belong::contains);
        return provinceLevel && !BELOW_CITY_OFFICIAL_MEDIA.matcher(name).find();
    }

    private static String category(Integer channelType) {
        if (null == channelType) return "";
        return switch (channelType) {
            case 2 -> "official-media";
            case 3 -> "media";
            case 4 -> "enterprise";
            default -> "";
        };
    }

    private static final class ChannelIndexes implements Serializable {
        private final int id;
        private final int channelName;
        private final int channelUrl;
        private final int officialUrl;
        private final int channelType;
        private final int status;
        private final int belong;

        private ChannelIndexes(StructType schema) {
            id = schema.fieldIndex("id");
            channelName = schema.fieldIndex("channel_name");
            channelUrl = optional(schema, "channel_url");
            officialUrl = schema.fieldIndex("official_url");
            channelType = schema.fieldIndex("channel_type");
            status = schema.fieldIndex("status");
            belong = optional(schema, "belong");
        }

        private static ChannelIndexes of(StructType schema) {
            for (String field : REQUIRED_COLUMNS) {
                if (!Arrays.asList(schema.fieldNames()).contains(field)) {
                    throw new IllegalArgumentException("collect_channel 输入缺少字段：" + field);
                }
            }
            return new ChannelIndexes(schema);
        }

        private static int optional(StructType schema, String field) {
            StructField item = Arrays.stream(schema.fields())
                    .filter(value -> value.name().equals(field))
                    .findFirst().orElse(null);
            return null == item ? -1 : schema.fieldIndex(field);
        }
    }
}
