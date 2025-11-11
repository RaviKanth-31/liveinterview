package com.example.Livecode.model;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

import lombok.Data;

@Data
public class Room {
    private final String id;
    private volatile String code = "";
    private volatile int languageId = 71; // default Python3 (example)
    private final Set<String> sessions = new CopyOnWriteArraySet<>();
    private volatile Instant lastModified = Instant.now();
    private final Map<String, Object> metadata = new ConcurrentHashMap<>();

    public Room(String id) { this.id = id; }
    public void setCode(String code) { this.code = code; this.lastModified = Instant.now(); }
}
