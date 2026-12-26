package com.asmsi.admin_system.chat;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.UserRepository;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;

import java.security.Principal;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * What the browser sends over the live chat connection:
 * /app/chat.send {to | groupId, content, clientId} and /app/chat.typing {to | groupId}.
 */
@Controller
public class ChatSocketController {

    private final ChatService chat;
    private final UserRepository users;

    public ChatSocketController(ChatService chat, UserRepository users) { this.chat = chat; this.users = users; }

    @MessageMapping("/chat.send")
    public void send(Principal principal, @Payload Map<String, Object> body) {
        User me = me(principal);
        if (me == null || body == null) return;
        try {
            chat.sendText(me, ChatController.id(body.get("to")), ChatController.id(body.get("groupId")),
                    body.get("content") == null ? null : String.valueOf(body.get("content")),
                    body.get("clientId") == null ? null : String.valueOf(body.get("clientId")));
        } catch (NoSuchElementException | IllegalArgumentException ignored) {
            // not a person or group they can write to: dropped (the page shows it as not sent)
        }
    }

    @MessageMapping("/chat.typing")
    public void typing(Principal principal, @Payload Map<String, Object> body) {
        User me = me(principal);
        if (me == null || body == null) return;
        chat.typing(me, ChatController.id(body.get("to")), ChatController.id(body.get("groupId")));
    }

    /** The signed-in person, read again so a disabled account stops at once. */
    private User me(Principal principal) {
        if (!(principal instanceof Authentication a) || !(a.getPrincipal() instanceof User u)) return null;
        return users.findById(u.getId()).filter(User::isApproved).orElse(null);
    }
}
