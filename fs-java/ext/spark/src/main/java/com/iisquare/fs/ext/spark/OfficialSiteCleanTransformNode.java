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

import java.io.Serializable;
import java.util.Arrays;
import java.util.Collections;

import static com.iisquare.fs.ext.spark.SiteEntryTransformSupport.*;

/**
 * 清洗全部政府官网。
 *
 * <p>输入为 MongoSource(collection=fs_spider_index) 或任意包含 url/title 的 Dataset。
 * 只要域名属于 gov.cn 或 gov.com.cn 即输出，不再要求命中特定归口关键词。
 * 全部解析和聚合均在 Java map / mapGroups 中完成，不使用 Spark SQL 表达式。</p>
 */
public class OfficialSiteCleanTransformNode extends DAGTransform<Dataset<Row>> {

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
        String urlField = options.at("/urlField").asText("url");
        String titleField = options.at("/titleField").asText("title");
        SiteIndexes indexes = SiteIndexes.of(input.schema(), urlField, titleField);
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
                (key, values) -> aggregate(values, true);
        return grouped.mapGroups(
                aggregator,
                Encoders.row(SITE_ENTRY_OUTPUT_SCHEMA)
        );
    }

    private static Candidate map(Row row, SiteIndexes indexes) {
        String url = normalizeUrl(string(row, indexes.url));
        String domain = urlHost(url);
        if (!validUrl(url, domain) || !governmentDomain(domain)) return null;
        String path = entryPath(url);
        String title = cleanName(string(row, indexes.title));
        String name = title.isEmpty() ? domain : title;
        if (path.isEmpty() || path.length() > PATH_MAX_LENGTH
                || name.length() > NAME_MAX_LENGTH) {
            return null;
        }

        Candidate candidate = new Candidate();
        candidate.setSourceId(stableId(url + "\n" + title));
        candidate.setName(name);
        candidate.setDomain(domain);
        candidate.setPath(path);
        candidate.setUrls(url);
        candidate.setCategory("government");
        candidate.setDescription("");
        candidate.setCategoryRank(0);
        candidate.setEnabledRank(0);
        candidate.setSignalMask(languageSignal(title));
        return candidate;
    }

    private static int languageSignal(String title) {
        return hasChinese(title) ? SIGNAL_CHINESE : 0;
    }

    private static final class SiteIndexes implements Serializable {
        private final int url;
        private final int title;

        private SiteIndexes(StructType schema, String urlField, String titleField) {
            url = schema.fieldIndex(urlField);
            title = Arrays.stream(schema.fieldNames()).anyMatch(titleField::equals)
                    ? schema.fieldIndex(titleField)
                    : -1;
        }

        private static SiteIndexes of(StructType schema, String urlField, String titleField) {
            if (!Arrays.asList(schema.fieldNames()).contains(urlField)) {
                throw new IllegalArgumentException("输入数据缺少 URL 字段：" + urlField);
            }
            return new SiteIndexes(schema, urlField, titleField);
        }
    }
}
