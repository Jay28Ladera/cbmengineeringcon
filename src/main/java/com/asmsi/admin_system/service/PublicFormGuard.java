package com.asmsi.admin_system.service;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Limits how often the forms open to the public can be sent, kept in memory: enough against guessing and spam. */
@Component
public class PublicFormGuard {
    private static final int MAX_KEYS = 20_000;
    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    /** Counts one try. False when this key already had max tries within the minutes. */
    public boolean allow(String key, int max, int minutes) {
        long now = System.currentTimeMillis(), since = now - minutes * 60_000L;
        if (hits.size() > MAX_KEYS) hits.entrySet().removeIf(e -> { synchronized (e.getValue()) { return e.getValue().isEmpty() || e.getValue().peekLast() < now - 3_600_000L; } });
        Deque<Long> d = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (d) {
            while (!d.isEmpty() && d.peekFirst() < since) d.pollFirst();
            if (d.size() >= max) return false;
            d.addLast(now);
            return true;
        }
    }
}
