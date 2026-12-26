package com.asmsi.admin_system.chat;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.AttachmentService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Callable;

/**
 * Chat: the Messages page, and what the chat (on every page, see /js/chat.js) loads over HTTP.
 * New messages travel over the live connection (ChatSocketController); pictures and files are sent here.
 * Every signed-in person can chat: it is not tied to a department.
 */
@Controller
@RequestMapping("/Messages")
public class ChatController {

    private final ChatService chat;

    public ChatController(ChatService chat) { this.chat = chat; }

    @GetMapping
    public String page(Model model) {
        model.addAttribute("activePage", "messages");
        return "messages";
    }

    @GetMapping("/api/contacts")
    @ResponseBody
    public ResponseEntity<?> contacts(@AuthenticationPrincipal User me) {
        return fresh(chat.contacts(me));
    }

    @GetMapping("/api/unread")
    @ResponseBody
    public ResponseEntity<?> unread(@AuthenticationPrincipal User me) {
        return fresh(Map.of("chats", chat.unread(me)));
    }

    @GetMapping("/api/history/{id}")
    @ResponseBody
    public ResponseEntity<?> history(@PathVariable Long id, @RequestParam(required = false) Long before, @AuthenticationPrincipal User me) {
        return answer(() -> chat.history(me, id, before));
    }

    @PostMapping("/api/read/{id}")
    @ResponseBody
    public ResponseEntity<?> read(@PathVariable Long id, @AuthenticationPrincipal User me) {
        chat.read(me, id);
        return ResponseEntity.noContent().build();
    }

    /** A text message over HTTP, used when the live connection is down. */
    @PostMapping("/api/send")
    @ResponseBody
    public ResponseEntity<?> send(@RequestBody Map<String, Object> body, @AuthenticationPrincipal User me) {
        return answer(() -> chat.sendText(me, id(body.get("to")), id(body.get("groupId")), str(body.get("content")), str(body.get("clientId"))));
    }

    /** A picture or file, with an optional caption. */
    @PostMapping("/api/file")
    @ResponseBody
    public ResponseEntity<?> file(@RequestParam("file") MultipartFile file,
                                  @RequestParam(required = false) Long to, @RequestParam(required = false) Long groupId,
                                  @RequestParam(required = false) String content, @RequestParam(required = false) String clientId,
                                  @AuthenticationPrincipal User me) {
        return answer(() -> chat.sendFile(me, to, groupId, file, content, clientId));
    }

    @GetMapping("/file/{id}")
    public ResponseEntity<?> open(@PathVariable Long id, @RequestParam(required = false) String download, @AuthenticationPrincipal User me) {
        return sendFile(id, false, download != null, me);
    }

    @GetMapping("/file/{id}/thumb")
    public ResponseEntity<?> thumb(@PathVariable Long id, @AuthenticationPrincipal User me) {
        return sendFile(id, true, false, me);
    }

    private ResponseEntity<?> sendFile(Long id, boolean thumb, boolean download, User me) {
        ChatService.FileOut f = chat.file(me, id, thumb).orElse(null);
        if (f == null) return ResponseEntity.notFound().build();
        if (f.redirect() != null) return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, f.redirect()).build();
        ChatMessage m = f.message();
        boolean inline = !download && (thumb || AttachmentService.opensInBrowser(m.fileType));
        String type = thumb && m.isImage() && !m.fileType.equals("image/gif") ? "image/jpeg" : m.fileType;
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                        .filename(m.fileName, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(f.bytes());
    }

    // ------------------------------------------------------------------ groups

    @GetMapping("/api/groups")
    @ResponseBody
    public ResponseEntity<?> groups(@AuthenticationPrincipal User me) {
        return fresh(chat.myGroups(me));
    }

    @PostMapping("/api/groups")
    @ResponseBody
    public ResponseEntity<?> createGroup(@RequestBody Map<String, Object> body, @AuthenticationPrincipal User me) {
        return answer(() -> chat.createGroup(me, str(body.get("name")), ids(body.get("members"))));
    }

    @GetMapping("/api/groups/{id}")
    @ResponseBody
    public ResponseEntity<?> group(@PathVariable Long id, @AuthenticationPrincipal User me) {
        return answer(() -> chat.groupDetails(me, id));
    }

    @GetMapping("/api/groups/{id}/history")
    @ResponseBody
    public ResponseEntity<?> groupHistory(@PathVariable Long id, @RequestParam(required = false) Long before, @AuthenticationPrincipal User me) {
        return answer(() -> chat.groupHistory(me, id, before));
    }

    @PostMapping("/api/groups/{id}/members")
    @ResponseBody
    public ResponseEntity<?> addMembers(@PathVariable Long id, @RequestBody Map<String, Object> body, @AuthenticationPrincipal User me) {
        return answer(() -> { chat.addMembers(me, id, ids(body.get("members"))); return Map.of("ok", true); });
    }

    @PostMapping("/api/groups/{id}/rename")
    @ResponseBody
    public ResponseEntity<?> rename(@PathVariable Long id, @RequestBody Map<String, Object> body, @AuthenticationPrincipal User me) {
        return answer(() -> { chat.rename(me, id, str(body.get("name"))); return Map.of("ok", true); });
    }

    @PostMapping("/api/groups/{id}/leave")
    @ResponseBody
    public ResponseEntity<?> leave(@PathVariable Long id, @AuthenticationPrincipal User me) {
        return answer(() -> { chat.leave(me, id); return Map.of("ok", true); });
    }

    @PostMapping("/api/groups/{id}/read")
    @ResponseBody
    public ResponseEntity<?> readGroup(@PathVariable Long id, @AuthenticationPrincipal User me) {
        return answer(() -> { chat.readGroup(me, id); return Map.of("ok", true); });
    }

    // ------------------------------------------------------------------ helpers

    private static ResponseEntity<?> fresh(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseEntity<?> answer(Callable<?> action) {
        try {
            return fresh(action.call());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", "The file could not be read. Please try again."));
        }
    }

    private static String str(Object o) { return o == null ? null : String.valueOf(o); }

    static Long id(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        String s = String.valueOf(o).strip();
        if (s.startsWith("g:")) s = s.substring(2);
        try { return s.isEmpty() ? null : Long.valueOf(s); } catch (NumberFormatException e) { return null; }
    }

    private static List<Long> ids(Object o) {
        if (!(o instanceof Collection<?> c)) return List.of();
        List<Long> out = new ArrayList<>();
        for (Object x : c) { Long v = id(x); if (v != null) out.add(v); }
        return out;
    }
}
