package com.iisquare.fs.web.agent.sandbox;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 用户 runtime 内的稳定技能目录名。
 *
 * 正常技能名（包括中文、空格和 Unicode）原样保留；只替换路径分隔符与控制字符。
 * 规范化后重名时追加技能标识，确保每个技能都能作为独立的只读挂载点。
 */
public final class SkillMountNames {

    private static final Pattern INVALID = Pattern.compile("[/\\\\\\p{Cntrl}]");
    private static final int MAX_UTF8_BYTES = 200;
    private static final String RESERVED_MANIFEST = ".manifest.json";

    private SkillMountNames() {
    }

    public static String directoryName(Integer skillId, String name) {
        return slug(name, skillId);
    }

    public static Map<Integer, String> resolve(Map<Integer, String> skillNames) {
        Map<Integer, String> bases = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : skillNames.entrySet()) {
            String base = slug(entry.getValue(), entry.getKey());
            bases.put(entry.getKey(), base);
            counts.put(base, counts.getOrDefault(base, 0) + 1);
        }
        Map<Integer, String> result = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : bases.entrySet()) {
            String base = entry.getValue();
            result.put(entry.getKey(), counts.getOrDefault(base, 0) > 1
                    ? base + "-" + entry.getKey() : base);
        }
        return result;
    }

    protected static String slug(String value, Integer skillId) {
        String name = Normalizer.normalize(Objects.toString(value, ""), Normalizer.Form.NFC).trim();
        name = INVALID.matcher(name).replaceAll("-");
        name = limitUtf8(name);
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)
                || RESERVED_MANIFEST.equals(name)) {
            return "skill-" + skillId;
        }
        return name;
    }

    private static String limitUtf8(String value) {
        int bytes = 0;
        int end = 0;
        while (end < value.length()) {
            int codePoint = value.codePointAt(end);
            int size = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > MAX_UTF8_BYTES) break;
            bytes += size;
            end += Character.charCount(codePoint);
        }
        return value.substring(0, end);
    }

}
