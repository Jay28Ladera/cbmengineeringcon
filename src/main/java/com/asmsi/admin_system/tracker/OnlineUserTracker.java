package com.asmsi.admin_system.tracker;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is connected to chat right now, by username. Counts connections, because every open tab has its own:
 * someone stays online until their last tab closes.
 */
@Component
public class OnlineUserTracker {

    private final Map<String, Integer> connections = new ConcurrentHashMap<>();

    /** @return true if this person just came online (first connection). */
    public boolean add(String username) {
        return connections.merge(username, 1, Integer::sum) == 1;
    }

    /** @return true if this person just went offline (last connection closed). */
    public boolean remove(String username) {
        if (!connections.containsKey(username)) return false;
        return connections.computeIfPresent(username, (k, v) -> v > 1 ? v - 1 : null) == null;
    }

    public boolean isOnline(String username) {
        return username != null && connections.containsKey(username);
    }

    public Set<String> getOnlineUsers() {
        return connections.keySet();
    }
}
