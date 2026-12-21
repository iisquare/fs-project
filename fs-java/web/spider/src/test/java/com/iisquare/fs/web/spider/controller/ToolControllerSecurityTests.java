package com.iisquare.fs.web.spider.controller;

import com.iisquare.fs.web.core.rbac.Permission;
import com.iisquare.fs.web.core.rbac.PermitControllerBase;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

public class ToolControllerSecurityTests {

    @Test
    public void controllerUsesRbacBaseType() {
        assertSame(PermitControllerBase.class, ToolController.class.getSuperclass());
    }

    @Test
    public void parseRequiresDedicatedPermission() throws Exception {
        assertPermission("parseAction", new Class<?>[]{String.class}, "spider:tool:parse");
    }

    @Test
    public void stateRequiresDedicatedPermission() throws Exception {
        assertPermission("stateAction", new Class<?>[0], "spider:tool:state");
    }

    private void assertPermission(String method, Class<?>[] parameterTypes, String expected) throws Exception {
        Permission permission = ToolController.class.getMethod(method, parameterTypes)
            .getAnnotation(Permission.class);
        assertNotNull("missing @Permission on " + method, permission);
        assertArrayEquals(new String[]{expected}, permission.value());
    }

}
