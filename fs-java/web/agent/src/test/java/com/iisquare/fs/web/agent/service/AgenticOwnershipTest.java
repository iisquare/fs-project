package com.iisquare.fs.web.agent.service;

import com.iisquare.fs.web.agent.dao.AgenticChatDao;
import com.iisquare.fs.web.agent.entity.AgenticChat;
import com.iisquare.fs.web.core.rbac.DefaultRbacService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Assert;
import org.junit.Test;

import java.util.Optional;

import static org.mockito.Mockito.*;

public class AgenticOwnershipTest {

    @Test
    public void ordinaryUserCannotReadAnotherUsersChat() {
        AgenticService service = new AgenticService();
        AgenticChatDao chatDao = mock(AgenticChatDao.class);
        DefaultRbacService rbac = mock(DefaultRbacService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        service.agenticChatDao = chatDao;
        service.rbacService = rbac;
        AgenticChat chat = AgenticChat.builder().id(9).createdUid(8).type("published").build();
        when(chatDao.findById(9)).thenReturn(Optional.of(chat));
        when(rbac.uid(request)).thenReturn(7);
        when(rbac.hasPermit(request, "agent", "agentic", "modify")).thenReturn(false);

        Assert.assertNull(service.chatInfo(9, request));
    }

    @Test
    public void ownershipAndManagementBoundariesAreExplicit() {
        AgenticService service = new AgenticService();
        DefaultRbacService rbac = mock(DefaultRbacService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        service.rbacService = rbac;
        when(rbac.uid(request)).thenReturn(7);

        Assert.assertTrue(service.ownedBy(7, request));
        Assert.assertFalse(service.ownedBy(8, request));
        when(rbac.hasPermit(request, "agent", "agentic", "modify")).thenReturn(true);
        Assert.assertTrue(service.canManageAll(request));
    }

}
