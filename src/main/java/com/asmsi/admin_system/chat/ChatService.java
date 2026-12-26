package com.asmsi.admin_system.chat;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.UserRepository;
import com.asmsi.admin_system.service.AttachmentService;
import com.asmsi.admin_system.service.PhotoStorageService;
import com.asmsi.admin_system.service.Thumbs;
import com.asmsi.admin_system.tracker.OnlineUserTracker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Chat between staff: one-to-one and group chats, with pictures and files.
 * Messages are pushed live over the chat connection (see ChatSocketConfig); the pages
 * load lists and older messages over plain HTTP from ChatController.
 *
 * Live queues each person listens to (/user/queue/…): messages (sent to me), sent (my own, for my other tabs),
 * typing, seen, group (group messages, mine included) and group-event (added, renamed, left).
 */
@Service
public class ChatService {

    public static final int MAX_TEXT = 4000, MAX_NAME = 80, MAX_MEMBERS = 300, PAGE = 40;
    public static final long MAX_FILE = AttachmentService.MAX_BYTES;

    private final ChatMessageRepository messages;
    private final ChatGroupRepository groups;
    private final ChatMemberRepository members;
    private final ChatFileRepository files;
    private final UserRepository users;
    private final SimpMessagingTemplate live;
    private final OnlineUserTracker online;

    @Autowired(required = false)
    private PhotoStorageService photos;

    public ChatService(ChatMessageRepository messages, ChatGroupRepository groups, ChatMemberRepository members,
                       ChatFileRepository files, UserRepository users, SimpMessagingTemplate live, OnlineUserTracker online) {
        this.messages = messages; this.groups = groups; this.members = members; this.files = files;
        this.users = users; this.live = live; this.online = online;
    }

    // ------------------------------------------------------------------ people

    private static String nameOf(User u) { return u.getName() == null || u.getName().isBlank() ? u.getUsername() : u.getName(); }

    private Map<Long, User> usersById(Collection<Long> ids) {
        Map<Long, User> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        for (User u : users.findAllById(new HashSet<>(ids))) out.put(u.getId(), u);
        return out;
    }

    /** Someone I may chat with: an approved account other than mine. */
    private User person(Long id, User me) {
        if (id == null || id.equals(me.getId())) throw new NoSuchElementException("Person not found");
        User u = users.findById(id).orElseThrow(() -> new NoSuchElementException("Person not found"));
        if (!u.isApproved()) throw new NoSuchElementException("Person not found");
        return u;
    }

    /** Everyone I can chat with, with the last message and unread count of our chat. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> contacts(User me) {
        Long my = me.getId();
        Map<Long, ChatMessage> last = new HashMap<>();
        for (ChatMessage m : messages.latestOf(my, PageRequest.of(0, 500))) {
            Long other = my.equals(m.senderId) ? m.toUserId : m.senderId;
            if (other != null) last.putIfAbsent(other, m);
        }
        Map<Long, Long> unread = new HashMap<>();
        for (Object[] r : messages.unreadBySender(my)) unread.put((Long) r[0], (Long) r[1]);

        List<Map<String, Object>> list = new ArrayList<>();
        for (User u : users.findByIsApprovedTrueOrderByNameAsc()) {
            if (u.getId().equals(my)) continue;
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("key", String.valueOf(u.getId()));
            c.put("name", nameOf(u));
            c.put("photo", u.getProfileImageUrl() == null || u.getProfileImageUrl().isBlank() ? null : u.getProfileImageUrl());
            c.put("online", online.isOnline(u.getUsername()));
            c.put("unread", unread.getOrDefault(u.getId(), 0L));
            ChatMessage m = last.get(u.getId());
            if (m != null) {
                c.put("last", preview(m));
                c.put("lastMine", my.equals(m.senderId));
                c.put("lastAt", at(m.sentAt));
            }
            list.add(c);
        }
        return list;
    }

    /** Unread chats, for the badge on the chat button. */
    @Transactional(readOnly = true)
    public long unread(User me) {
        long n = messages.countByToUserIdAndSeenAtIsNull(me.getId());
        for (Object[] r : messages.unreadByGroup(me.getId())) n += (Long) r[1];
        return n;
    }

    // ------------------------------------------------------------------ one-to-one

    /** The newest 40 messages with someone (oldest first), or the 40 before a message. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(User me, Long otherId, Long before) {
        User other = person(otherId, me);
        List<ChatMessage> rows = messages.conversation(me.getId(), other.getId(), before == null ? Long.MAX_VALUE : before, PageRequest.of(0, PAGE));
        Map<Long, User> who = Map.of(me.getId(), me, other.getId(), other);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) out.add(json(rows.get(i), who, null));
        return out;
    }

    /** I have read my chat with someone: tell them, for "Seen". */
    @Transactional
    public void read(User me, Long otherId) {
        User other = users.findById(otherId == null ? -1L : otherId).orElse(null);
        if (other == null) return;
        if (messages.markRead(me.getId(), other.getId(), LocalDateTime.now()) > 0) {
            Map<String, Object> ev = Map.of("from", String.valueOf(me.getId()));
            afterCommit(() -> live.convertAndSendToUser(other.getUsername(), "/queue/seen", ev));
        }
    }

    // ------------------------------------------------------------------ sending

    /** A text message to a person (to) or a group. */
    @Transactional
    public Map<String, Object> sendText(User me, Long to, Long groupId, String content, String clientId) {
        String text = cleanText(content);
        if (text.isEmpty()) throw new IllegalArgumentException("Type a message first.");
        ChatMessage m = newMessage(me, to, groupId);
        m.content = text;
        messages.save(m);
        return deliver(m, me, clientId);
    }

    /** A picture or file (with an optional caption) to a person or a group. */
    @Transactional
    public Map<String, Object> sendFile(User me, Long to, Long groupId, MultipartFile f, String caption, String clientId) throws IOException {
        if (f == null || f.isEmpty()) throw new IllegalArgumentException("Choose a picture or file to send.");
        String name = f.getOriginalFilename() == null ? "file" : f.getOriginalFilename().replaceAll("^.*[\\\\/]", "").replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) name = "file";
        String type = AttachmentService.typeOf(name);
        if (type == null && f.getContentType() != null && Set.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.getContentType().toLowerCase(Locale.ROOT))) {
            type = f.getContentType().toLowerCase(Locale.ROOT);   // a pasted picture named "image" with no extension
            name = name + "." + type.substring(6).replace("jpeg", "jpg");
        }
        if (type == null) throw new IllegalArgumentException("\"" + name + "\" can't be sent. Send pictures, PDF, Word, Excel, PowerPoint, CAD (DWG/DXF), text or ZIP files.");
        if (f.getSize() > MAX_FILE) throw new IllegalArgumentException("\"" + name + "\" is larger than 10 MB.");

        ChatMessage m = newMessage(me, to, groupId);
        String text = cleanText(caption);
        m.content = text.isEmpty() ? null : text;
        m.fileName = name.length() > 200 ? name.substring(name.length() - 200) : name;
        m.fileType = type;
        m.fileSize = f.getSize();
        byte[] bytes = f.getBytes();
        PhotoStorageService.Upload up = m.isImage() && photos != null ? photos.upload(bytes, "chat") : null;
        if (up != null) { m.fileUrl = up.url(); m.fileCloudId = up.publicId(); }
        messages.save(m);
        if (up == null) files.save(new ChatFile(m.id, bytes, m.isImage() ? Thumbs.of(bytes, type) : null));
        return deliver(m, me, clientId);
    }

    private ChatMessage newMessage(User me, Long to, Long groupId) {
        ChatMessage m = new ChatMessage();
        m.senderId = me.getId();
        if (groupId != null) {
            requireMember(groupId, me);
            m.groupId = groupId;
            m.seenAt = m.sentAt;   // group read state is kept per member
        } else {
            m.toUserId = person(to, me).getId();
        }
        return m;
    }

    /** Pushes a saved message to whoever should see it, once it is saved for good. */
    private Map<String, Object> deliver(ChatMessage m, User me, String clientId) {
        Map<String, Object> out = json(m, Map.of(me.getId(), me), clientId);
        if (m.groupId != null) {
            members.markRead(m.groupId, me.getId(), m.id);
            List<String> to = usernamesOf(members.findByGroupIdOrderByJoinedAtAscIdAsc(m.groupId));
            afterCommit(() -> to.forEach(u -> live.convertAndSendToUser(u, "/queue/group", out)));
        } else {
            String other = users.findById(m.toUserId).map(User::getUsername).orElse(null);
            afterCommit(() -> {
                if (other != null) live.convertAndSendToUser(other, "/queue/messages", out);
                live.convertAndSendToUser(me.getUsername(), "/queue/sent", out);
            });
        }
        return out;
    }

    /** "is typing…" to a person or to the others in a group. */
    @Transactional(readOnly = true)
    public void typing(User me, Long to, Long groupId) {
        if (groupId != null) {
            if (!members.existsByGroupIdAndUserId(groupId, me.getId())) return;
            Map<String, Object> ev = Map.of("from", String.valueOf(me.getId()), "groupId", groupId);
            for (ChatMember c : members.findByGroupIdOrderByJoinedAtAscIdAsc(groupId)) {
                if (c.userId.equals(me.getId())) continue;
                users.findById(c.userId).ifPresent(u -> live.convertAndSendToUser(u.getUsername(), "/queue/typing", ev));
            }
        } else if (to != null && !to.equals(me.getId())) {
            users.findById(to).ifPresent(u -> live.convertAndSendToUser(u.getUsername(), "/queue/typing", Map.of("from", String.valueOf(me.getId()))));
        }
    }

    // ------------------------------------------------------------------ files

    public record FileOut(ChatMessage message, byte[] bytes, String redirect) {}

    /** A file from a chat I am in: its bytes, or for a picture on Cloudinary its address. */
    @Transactional(readOnly = true)
    public Optional<FileOut> file(User me, Long messageId, boolean thumb) {
        ChatMessage m = messages.findById(messageId).orElse(null);
        if (m == null || !m.hasFile() || !canSee(me, m)) return Optional.empty();
        if (m.fileUrl != null) return Optional.of(new FileOut(m, null, thumb ? PhotoStorageService.previewOf(m.fileUrl) : m.fileUrl));
        return files.findById(m.id).map(f -> new FileOut(m, thumb && f.thumb != null ? f.thumb : f.data, null));
    }

    private boolean canSee(User me, ChatMessage m) {
        if (m.groupId != null) return members.existsByGroupIdAndUserId(m.groupId, me.getId());
        return me.getId().equals(m.senderId) || me.getId().equals(m.toUserId);
    }

    // ------------------------------------------------------------------ groups

    public ChatGroup requireMember(Long groupId, User me) {
        if (groupId == null || !members.existsByGroupIdAndUserId(groupId, me.getId())) throw new NoSuchElementException("Group not found");
        return groups.findById(groupId).orElseThrow(() -> new NoSuchElementException("Group not found"));
    }

    /** My groups with the last message and unread count. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myGroups(User me) {
        List<ChatMember> mine = members.findByUserId(me.getId());
        if (mine.isEmpty()) return List.of();
        Set<Long> ids = mine.stream().map(c -> c.groupId).collect(Collectors.toSet());
        Map<Long, Long> counts = new HashMap<>(), unread = new HashMap<>();
        for (Object[] r : members.countIn(ids)) counts.put((Long) r[0], (Long) r[1]);
        for (Object[] r : messages.unreadByGroup(me.getId())) unread.put((Long) r[0], (Long) r[1]);
        Map<Long, ChatMessage> latest = new HashMap<>();
        for (ChatMessage m : messages.latestInGroups(ids)) latest.put(m.groupId, m);
        Map<Long, User> who = usersById(latest.values().stream().map(m -> m.senderId).toList());

        List<Map<String, Object>> out = new ArrayList<>();
        for (ChatGroup g : groups.findAllById(ids)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", "g:" + g.id);
            row.put("id", g.id);
            row.put("name", g.name);
            row.put("memberCount", counts.getOrDefault(g.id, 0L));
            row.put("unread", unread.getOrDefault(g.id, 0L));
            ChatMessage last = latest.get(g.id);
            if (last != null) {
                row.put("last", preview(last));
                row.put("lastMine", me.getId().equals(last.senderId));
                row.put("lastSystem", last.note);
                User u = who.get(last.senderId);
                row.put("lastFromName", u == null ? "" : firstName(nameOf(u)));
            }
            row.put("lastAt", at(last != null ? last.sentAt : g.createdAt));
            out.add(row);
        }
        out.sort((a, b) -> String.valueOf(b.get("lastAt")).compareTo(String.valueOf(a.get("lastAt"))));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> groupDetails(User me, Long groupId) {
        ChatGroup g = requireMember(groupId, me);
        List<ChatMember> list = members.findByGroupIdOrderByJoinedAtAscIdAsc(groupId);
        Map<Long, User> who = usersById(list.stream().map(c -> c.userId).toList());
        List<Map<String, Object>> people = new ArrayList<>();
        for (ChatMember c : list) {
            User u = who.get(c.userId);
            if (u == null) continue;
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("key", String.valueOf(u.getId()));
            p.put("name", nameOf(u));
            p.put("photo", u.getProfileImageUrl() == null || u.getProfileImageUrl().isBlank() ? null : u.getProfileImageUrl());
            p.put("admin", u.getId().equals(g.createdBy));
            people.add(p);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", g.id);
        out.put("name", g.name);
        out.put("members", people);
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> groupHistory(User me, Long groupId, Long before) {
        requireMember(groupId, me);
        List<ChatMessage> rows = messages.inGroup(groupId, before == null ? Long.MAX_VALUE : before, PageRequest.of(0, PAGE));
        Map<Long, User> who = usersById(rows.stream().map(m -> m.senderId).toList());
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) out.add(json(rows.get(i), who, null));
        return out;
    }

    @Transactional
    public Map<String, Object> createGroup(User me, String name, Collection<Long> people) {
        String clean = cleanName(name);
        Set<Long> ids = validPeople(people);
        ids.remove(me.getId());
        if (ids.isEmpty()) throw new IllegalArgumentException("Add at least one person to the group.");
        if (ids.size() + 1 > MAX_MEMBERS) throw new IllegalArgumentException("A group can have at most " + MAX_MEMBERS + " people.");
        ChatGroup g = new ChatGroup();
        g.name = clean;
        g.createdBy = me.getId();
        groups.save(g);
        addMember(g.id, me.getId());
        for (Long id : ids) addMember(g.id, id);
        note(g, me, "created the group");
        tellMembers(g.id, "added");
        return Map.of("id", g.id, "name", g.name);
    }

    @Transactional
    public void addMembers(User me, Long groupId, Collection<Long> people) {
        ChatGroup g = requireMember(groupId, me);
        Set<Long> ids = validPeople(people);
        ids.removeIf(id -> members.existsByGroupIdAndUserId(groupId, id));
        if (ids.isEmpty()) return;
        if (members.countByGroupId(groupId) + ids.size() > MAX_MEMBERS) throw new IllegalArgumentException("A group can have at most " + MAX_MEMBERS + " people.");
        for (Long id : ids) addMember(groupId, id);
        String names = usersById(ids).values().stream().map(ChatService::nameOf).sorted().collect(Collectors.joining(", "));
        note(g, me, "added " + names);
        tellMembers(groupId, "added");
    }

    @Transactional
    public void rename(User me, Long groupId, String name) {
        ChatGroup g = requireMember(groupId, me);
        g.name = cleanName(name);
        groups.save(g);
        note(g, me, "renamed the group to \"" + g.name + "\"");
        tellMembers(groupId, "updated");
    }

    @Transactional
    public void leave(User me, Long groupId) {
        ChatGroup g = requireMember(groupId, me);
        note(g, me, "left the group");
        members.findByGroupIdAndUserId(groupId, me.getId()).ifPresent(members::delete);
        tellMembers(groupId, "updated");
        Map<String, Object> ev = Map.of("type", "left", "groupId", groupId);
        afterCommit(() -> live.convertAndSendToUser(me.getUsername(), "/queue/group-event", ev));
    }

    @Transactional
    public void readGroup(User me, Long groupId) {
        requireMember(groupId, me);
        Long max = messages.maxIdIn(groupId);
        if (max != null) members.markRead(groupId, me.getId(), max);
    }

    private void addMember(Long groupId, Long userId) {
        ChatMember c = new ChatMember();
        c.groupId = groupId;
        c.userId = userId;
        members.save(c);
    }

    /** A line in the middle of the group chat: "Ana added Ben". */
    private void note(ChatGroup g, User me, String text) {
        ChatMessage m = new ChatMessage();
        m.senderId = me.getId();
        m.groupId = g.id;
        m.note = true;
        m.content = nameOf(me) + " " + text;
        m.seenAt = m.sentAt;
        messages.save(m);
        members.markRead(g.id, me.getId(), m.id);
    }

    private void tellMembers(Long groupId, String type) {
        Map<String, Object> ev = Map.of("type", type, "groupId", groupId);
        List<String> to = usernamesOf(members.findByGroupIdOrderByJoinedAtAscIdAsc(groupId));
        afterCommit(() -> to.forEach(u -> live.convertAndSendToUser(u, "/queue/group-event", ev)));
    }

    private List<String> usernamesOf(List<ChatMember> list) {
        return usersById(list.stream().map(c -> c.userId).toList()).values().stream().map(User::getUsername).toList();
    }

    private Set<Long> validPeople(Collection<Long> ids) {
        Set<Long> out = new LinkedHashSet<>();
        if (ids == null || ids.isEmpty()) return out;
        for (User u : users.findAllById(new HashSet<>(ids))) if (u.isApproved()) out.add(u.getId());
        return out;
    }

    // ------------------------------------------------------------------ helpers

    /** Runs after the transaction commits (so nobody is told of a message that was not saved), or now if there is none. */
    private static void afterCommit(Runnable r) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { r.run(); }
            });
        } else r.run();
    }

    private Map<String, Object> json(ChatMessage m, Map<Long, User> who, String clientId) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", m.id);
        r.put("from", String.valueOf(m.senderId));
        User u = who.get(m.senderId);
        if (u != null) r.put("fromName", nameOf(u));
        if (m.toUserId != null) r.put("to", String.valueOf(m.toUserId));
        if (m.groupId != null) r.put("groupId", m.groupId);
        r.put("content", m.content == null ? "" : m.content);
        r.put("at", at(m.sentAt));
        r.put("seen", m.groupId == null && m.seenAt != null);
        if (m.note) r.put("note", true);
        if (m.hasFile()) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("name", m.fileName);
            f.put("type", m.fileType);
            f.put("size", m.fileSize);
            f.put("image", m.isImage());
            f.put("url", m.fileUrl != null ? m.fileUrl : "/Messages/file/" + m.id);
            if (m.isImage()) f.put("thumb", m.fileUrl != null ? PhotoStorageService.previewOf(m.fileUrl) : "/Messages/file/" + m.id + "/thumb");
            r.put("file", f);
        }
        if (clientId != null && !clientId.isBlank()) r.put("clientId", clientId.length() > 40 ? clientId.substring(0, 40) : clientId);
        return r;
    }

    static String at(LocalDateTime t) { return t == null ? null : t.withNano(0).toString(); }

    static String preview(ChatMessage m) {
        String text = m.content == null ? "" : m.content.replaceAll("\\s+", " ").strip();
        if (m.hasFile()) text = (m.isImage() ? "📷 Photo" : "📎 " + m.fileName) + (text.isEmpty() ? "" : " · " + text);
        return text.length() > 80 ? text.substring(0, 79) + "…" : text;
    }

    private static String cleanText(String s) {
        String t = s == null ? "" : s.strip();
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }

    private static String cleanName(String name) {
        String clean = name == null ? "" : name.replaceAll("\\s+", " ").strip();
        if (clean.isEmpty()) throw new IllegalArgumentException("Give the group a name.");
        return clean.length() > MAX_NAME ? clean.substring(0, MAX_NAME) : clean;
    }

    static String firstName(String name) {
        String n = name == null ? "" : name.strip();
        int comma = n.indexOf(',');
        if (comma > 0) {
            String rest = n.substring(comma + 1).strip();
            if (!rest.isEmpty()) return rest.split("\\s+")[0];
        }
        return n.isEmpty() ? n : n.split("\\s+")[0];
    }
}
