package com.example.Livecode.controller;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.Livecode.model.Room;

@RestController
@RequestMapping("/api")
public class RoomRestController {

    // For demo: simple in-memory map shared? We'll create new rooms on every request; 
    // In real project, room registry should be centralized (shared with WS handler).
    private static final ConcurrentHashMap<String, Room> roomStore = new ConcurrentHashMap<>();
    @GetMapping("/")
    public String sendResponse(){
        return "Hello";
    }
    @PostMapping("/create-room")
    public ResponseEntity<?> createRoom() {
        String id = UUID.randomUUID().toString();
        Room r = new Room(id);
        roomStore.put(id, r);
        return ResponseEntity.ok().body(java.util.Map.of("roomId", id));
    }

    @GetMapping("/health")
    public ResponseEntity<?> health() {
        return ResponseEntity.ok(java.util.Map.of("ok", true));
    }
}
