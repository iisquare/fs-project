package com.iisquare.fs.ext.spark;

import org.apache.spark.sql.Row;
import org.apache.spark.sql.RowFactory;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.StructType;

import java.io.Serializable;
import java.text.Normalizer;
import java.util.Iterator;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 网站入口批处理节点共用的 Java map 编码与聚合工具。
 */
final class SiteEntryTransformSupport {

    static final int URL_MAX_LENGTH = 2048;
    static final int PATH_MAX_LENGTH = 512;
    static final int DOMAIN_MAX_LENGTH = 255;
    static final int NAME_MAX_LENGTH = 255;
    static final int SIGNAL_CHINESE = 1;
    private static final Pattern DOMAIN_PATTERN =
            Pattern.compile("^[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?$");
    private static final Pattern ROOT_FILE_PATTERN =
            Pattern.compile("^/[^/]*\\.[^/]+$");
    private static final Pattern HAN_PATTERN = Pattern.compile("\\p{IsHan}");
    static final StructType SITE_ENTRY_OUTPUT_SCHEMA = new StructType()
            .add("name", DataTypes.StringType, false)
            .add("domain", DataTypes.StringType, false)
            .add("path", DataTypes.StringType, false)
            .add("url", DataTypes.StringType, false)
            .add("category", DataTypes.StringType, false)
            .add("status", DataTypes.IntegerType, false)
            .add("description", DataTypes.StringType, false)
            .add("created_time", DataTypes.LongType, false)
            .add("updated_time", DataTypes.LongType, false);

    private SiteEntryTransformSupport() {
    }

    static String string(Row row, int index) {
        if (index < 0 || row.isNullAt(index)) return "";
        Object value = row.get(index);
        return null == value ? "" : String.valueOf(value).trim();
    }

    /**
     * 清理引号、零宽字符和异常空白；英文单词间保留一个空格，汉字相邻空白移除。
     */
    static String cleanName(String value) {
        if (null == value) return "";
        String name = Normalizer.normalize(value, Normalizer.Form.NFC)
                .replaceAll("[\\u200B-\\u200D\\uFEFF]", "")
                .replaceAll("[\\p{Cc}\\p{Z}\\s]+", " ")
                .replaceAll("[\"'“”‘’＂＇]", "")
                .replaceAll("(?<=\\p{IsHan})\\s+|\\s+(?=\\p{IsHan})", "")
                .trim();
        return name.replaceAll("^[\\s|｜:：_\\-]+|[\\s|｜:：_\\-]+$", "");
    }

    static boolean hasChinese(String value) {
        return HAN_PATTERN.matcher(value).find();
    }

    static Integer integer(Row row, int index) {
        if (index < 0 || row.isNullAt(index)) return null;
        Object value = row.get(index);
        if (value instanceof Number number) return number.intValue();
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Long longValue(Row row, int index) {
        if (index < 0 || row.isNullAt(index)) return null;
        Object value = row.get(index);
        if (value instanceof Number number) return number.longValue();
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String normalizeUrl(String value) {
        if (value.isEmpty()) return "";
        String lower = value.toLowerCase(Locale.ROOT);
        String normalized = value;
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            int start = 0;
            while (start < value.length() && value.charAt(start) == '/') start++;
            normalized = "https://" + value.substring(start);
        }
        int authorityEnd = firstIndexOf(normalized, normalized.indexOf("://") + 3, '/', '?', '#');
        if (authorityEnd >= 0 && normalized.charAt(authorityEnd) == '/'
                && normalized.substring(authorityEnd).matches("/+")) {
            return normalized.substring(0, authorityEnd);
        }
        return normalized;
    }

    static String urlHost(String url) {
        String host = authority(url);
        int at = host.lastIndexOf('@');
        if (at >= 0) host = host.substring(at + 1);
        host = host.toLowerCase(Locale.ROOT);
        int colon = host.lastIndexOf(':');
        if (colon > 0 && host.substring(colon + 1).matches("\\d+")) {
            host = host.substring(0, colon);
        }
        while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return host;
    }

    static String normalizeDomain(String value) {
        String domain = value.trim().toLowerCase(Locale.ROOT);
        int scheme = domain.indexOf("://");
        if (scheme >= 0) domain = domain.substring(scheme + 3);
        int end = firstIndexOf(domain, '/', '?', '#');
        if (end >= 0) domain = domain.substring(0, end);
        int colon = domain.lastIndexOf(':');
        if (colon > 0 && domain.substring(colon + 1).matches("\\d+")) {
            domain = domain.substring(0, colon);
        }
        while (domain.startsWith(".")) domain = domain.substring(1);
        while (domain.endsWith(".")) domain = domain.substring(0, domain.length() - 1);
        return domain;
    }

    static boolean validUrl(String url, String host) {
        return !url.isEmpty() && url.length() <= URL_MAX_LENGTH
                && validDomain(host);
    }

    static boolean validDomain(String domain) {
        return domain.length() <= DOMAIN_MAX_LENGTH && DOMAIN_PATTERN.matcher(domain).matches();
    }

    static boolean governmentDomain(String domain) {
        return "gov.cn".equals(domain) || domain.endsWith(".gov.cn")
                || "gov.com.cn".equals(domain) || domain.endsWith(".gov.com.cn");
    }

    static String entryPath(String url) {
        int scheme = url.indexOf("://");
        if (scheme < 0) return "";
        int hostStart = scheme + 3;
        int pathStart = firstIndexOf(url, hostStart, '/', '?', '#');
        if (pathStart < 0 || url.charAt(pathStart) != '/') return "/";
        int query = firstIndexOf(url, pathStart, '?', '#');
        String rawPath = url.substring(pathStart, query < 0 ? url.length() : query)
                .replaceAll("/{2,}", "/");
        if (rawPath.isEmpty() || "/".equals(rawPath)) return "/";
        if (ROOT_FILE_PATTERN.matcher(rawPath).matches()) return "/";
        int nextSlash = rawPath.indexOf('/', 1);
        return nextSlash < 0 ? rawPath + "/" : rawPath.substring(0, nextSlash + 1);
    }

    static String urlKey(String url) {
        String value = url.toLowerCase(Locale.ROOT);
        int scheme = value.indexOf("://");
        if (scheme >= 0) value = value.substring(scheme + 3);
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    static String joinUrls(String... urls) {
        TreeSet<String> values = new TreeSet<>();
        for (String url : urls) {
            if (null != url && !url.isEmpty()) values.add(url);
        }
        StringBuilder result = new StringBuilder();
        for (String url : values) {
            if (result.length() > 0 && result.length() + 1 + url.length() > URL_MAX_LENGTH) continue;
            if (result.length() > 0) result.append('\n');
            result.append(url);
        }
        return result.toString();
    }

    static String groupKey(Candidate candidate) {
        return candidate.getDomain().length() + ":" + candidate.getDomain() + candidate.getPath();
    }

    static long stableId(String value) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < value.length(); i++) {
            hash ^= value.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    static Row aggregate(Iterator<Candidate> iterator, boolean languageRequired) {
        Candidate representative = null;
        TreeSet<String> urls = new TreeSet<>();
        boolean enabled = false;
        int signalMask = 0;
        while (iterator.hasNext()) {
            Candidate item = iterator.next();
            enabled |= item.getEnabledRank() == 0;
            signalMask |= item.getSignalMask();
            for (String url : item.getUrls().split("\n")) {
                if (!url.isEmpty()) urls.add(url);
            }
            if (null == representative || better(item, representative)) {
                representative = item;
            }
        }
        if (null == representative) {
            throw new IllegalStateException("网站入口聚合分组为空");
        }
        String url = boundedUrls(urls);
        long now = System.currentTimeMillis();
        boolean targetEnabled = languageRequired
                ? (signalMask & SIGNAL_CHINESE) != 0
                : enabled;
        return RowFactory.create(
                representative.getName(),
                representative.getDomain(),
                representative.getPath(),
                url,
                representative.getCategory(),
                targetEnabled ? 1 : 2,
                representative.getDescription(),
                now,
                now
        );
    }

    private static boolean better(Candidate left, Candidate right) {
        if (left.getEnabledRank() != right.getEnabledRank()) {
            return left.getEnabledRank() < right.getEnabledRank();
        }
        if (left.getCategoryRank() != right.getCategoryRank()) {
            return left.getCategoryRank() < right.getCategoryRank();
        }
        if (left.getSourceId() != right.getSourceId()) {
            return left.getSourceId() < right.getSourceId();
        }
        int name = left.getName().compareTo(right.getName());
        return name != 0 ? name < 0 : left.getUrls().compareTo(right.getUrls()) < 0;
    }

    private static String boundedUrls(TreeSet<String> urls) {
        StringBuilder result = new StringBuilder();
        for (String url : urls) {
            if (url.length() > URL_MAX_LENGTH) continue;
            if (result.length() > 0 && result.length() + 1 + url.length() > URL_MAX_LENGTH) continue;
            if (result.length() > 0) result.append('\n');
            result.append(url);
        }
        return result.toString();
    }

    private static String authority(String url) {
        int scheme = url.indexOf("://");
        if (scheme < 0) return "";
        int start = scheme + 3;
        int end = firstIndexOf(url, start, '/', '?', '#');
        return url.substring(start, end < 0 ? url.length() : end);
    }

    private static int firstIndexOf(String value, int from, char... targets) {
        int result = -1;
        for (char target : targets) {
            int index = value.indexOf(target, from);
            if (index >= 0 && (result < 0 || index < result)) result = index;
        }
        return result;
    }

    private static int firstIndexOf(String value, char... targets) {
        return firstIndexOf(value, 0, targets);
    }

    /**
     * Java map 阶段的中间记录，仅保存目标表聚合所需字段。
     */
    public static class Candidate implements Serializable {
        private long sourceId;
        private String name = "";
        private String domain = "";
        private String path = "";
        private String urls = "";
        private String category = "";
        private String description = "";
        private int categoryRank = 99;
        private int enabledRank = 1;
        private int signalMask;

        public Candidate() {
        }

        public long getSourceId() {
            return sourceId;
        }

        public void setSourceId(long sourceId) {
            this.sourceId = sourceId;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getDomain() {
            return domain;
        }

        public void setDomain(String domain) {
            this.domain = domain;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public String getUrls() {
            return urls;
        }

        public void setUrls(String urls) {
            this.urls = urls;
        }

        public String getCategory() {
            return category;
        }

        public void setCategory(String category) {
            this.category = category;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public int getCategoryRank() {
            return categoryRank;
        }

        public void setCategoryRank(int categoryRank) {
            this.categoryRank = categoryRank;
        }

        public int getEnabledRank() {
            return enabledRank;
        }

        public void setEnabledRank(int enabledRank) {
            this.enabledRank = enabledRank;
        }

        public int getSignalMask() {
            return signalMask;
        }

        public void setSignalMask(int signalMask) {
            this.signalMask = signalMask;
        }

    }
}
