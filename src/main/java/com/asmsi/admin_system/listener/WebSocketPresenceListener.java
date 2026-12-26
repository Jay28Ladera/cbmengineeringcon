package com.asmsi.admin_system.listener;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.tracker.OnlineUserTracker;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;
import java.util.Map;

/** Keeps the list of who is online, and tells everyone when someone comes online or leaves. */
@Component
public class WebSocketPresenceListener {

    private final OnlineUserTracker tracker;
    private final SimpMessagingTemplate live;

    public WebSocketPresenceListener(OnlineUserTracker tracker, SimpMessagingTemplate live) {
        this.tracker = tracker;
        this.live = live;
    }

    @EventListener
    public void connected(SessionConnectedEvent event) {
        Principal p = event.getUser();
        if (p != null && tracker.add(p.getName())) tell(p, true);
    }

    @EventListener
    public void disconnected(SessionDisconnectEvent event) {
        Principal p = event.getUser();
        if (p != null && tracker.remove(p.getName())) tell(p, false);
    }

    private void tell(Principal p, boolean online) {
        if (p instanceof Authentication a && a.getPrincipal() instanceof User u) {
            live.convertAndSend("/topic/presence", Map.of("key", String.valueOf(u.getId()), "online", online));
        }
    }
}
