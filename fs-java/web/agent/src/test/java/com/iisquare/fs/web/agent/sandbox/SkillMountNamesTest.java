package com.iisquare.fs.web.agent.sandbox;

import org.junit.Assert;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

public class SkillMountNamesTest {

    @Test
    public void duplicateSanitizedNamesRemainUnique() {
        Map<Integer, String> source = new LinkedHashMap<>();
        source.put(7, "文档转换");
        source.put(9, "A/B");
        source.put(11, "A\\B");

        Map<Integer, String> names = SkillMountNames.resolve(source);

        Assert.assertEquals("文档转换", names.get(7));
        Assert.assertEquals("A-B-9", names.get(9));
        Assert.assertEquals("A-B-11", names.get(11));
        Assert.assertEquals(3, names.values().stream().distinct().count());
    }

    @Test
    public void spacesAndUnicodeRemainReadable() {
        Map<Integer, String> source = new LinkedHashMap<>();
        source.put(21, "合同 审查");

        Map<Integer, String> names = SkillMountNames.resolve(source);

        Assert.assertEquals("合同 审查", names.get(21));
    }

}
