package com.example.Livecode.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.Livecode.dto.WSMessage;
import com.example.Livecode.model.Room;
import com.example.Livecode.service.Judge0Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal text-websocket handler. Clients exchange JSON messages of WSMessage type.
 */
@Component
public class RoomWebSocketHandler extends TextWebSocketHandler {
    private static final Logger LOG = LoggerFactory.getLogger(RoomWebSocketHandler.class);
    private final ObjectMapper mapper = new ObjectMapper();

    // in-memory rooms
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    // map sessionId -> WebSocketSession
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    private final Judge0Service judge0Service;

    public RoomWebSocketHandler(Judge0Service judge0Service) {
        this.judge0Service = judge0Service;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String sid = session.getId();
        sessions.put(sid, session);
        LOG.info("WS connected: {}", sid);
        // optionally, you can require authentication here by inspecting headers
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        String payload = message.getPayload();
        WSMessage msg = mapper.readValue(payload, WSMessage.class);

        switch (msg.type) {
            case "join" -> handleJoin(session, msg);
            case "code-change" -> handleCodeChange(session, msg);
            case "cursor" -> broadcastToRoomExceptSender(session, msg.roomId, msg);
            case "run" -> handleRun(session, msg);
            case "request-room" -> sendRoomSnapshot(session, msg.roomId);
            default -> LOG.warn("Unknown message type: {}", msg.type);
        }
    }

    private void handleJoin(WebSocketSession session, WSMessage msg) throws IOException {
        String roomId = (msg.roomId == null || msg.roomId.isBlank()) ? UUID.randomUUID().toString() : msg.roomId;
        rooms.computeIfAbsent(roomId, Room::new);
        Room r = rooms.get(roomId);
        r.getSessions().add(session.getId());
        // send ack with current state
        WSMessage ack = new WSMessage();
        ack.type = "joined";
        ack.roomId = roomId;
        ack.code = r.getCode();
        ack.languageId = r.getLanguageId();
        ack.payload = Map.of("sessionId", session.getId());
        session.sendMessage(new TextMessage(mapper.writeValueAsString(ack)));

        // notify others
        WSMessage peer = new WSMessage();
        peer.type = "peer-joined";
        peer.roomId = roomId;
        peer.sessionId = session.getId();
        peer.username = msg.username;
        broadcastToRoomExceptSender(session, roomId, peer);
    }

    private void handleCodeChange(WebSocketSession session, WSMessage msg) throws IOException {
        if (msg.roomId == null) return;
        Room r = rooms.get(msg.roomId);
        if (r == null) return;
        if (msg.code != null) r.setCode(msg.code);
        if (msg.languageId != null) r.setLanguageId(msg.languageId);
        // broadcast to other clients
        WSMessage out = new WSMessage();
        out.type = "code-update";
        out.roomId = msg.roomId;
        out.code = msg.code;
        out.languageId = msg.languageId;
        out.sessionId = session.getId();
        broadcastToRoomExceptSender(session, msg.roomId, out);
    }

    private void handleRun(WebSocketSession session, WSMessage msg) throws IOException {
        if (msg.roomId == null) {
            sendError(session, "no roomId provided for run");
            return;
        }
        Room r = rooms.get(msg.roomId);
        if (r == null) {
            sendError(session, "room not found");
            return;
        }
        String source = msg.code != null ? msg.code : r.getCode();
        int lang = (msg.languageId != null) ? msg.languageId : r.getLanguageId();
        String stdin = msg.stdin == null ? "" : msg.stdin;

        // send execution-started event back to requester
        WSMessage started = new WSMessage();
        started.type = "execution-started";
        started.roomId = msg.roomId;
        session.sendMessage(new TextMessage(mapper.writeValueAsString(started)));

        // submit to Judge0 (async) and stream the final result back
        judge0Service.submitAndPoll(source, stdin, lang)
                .whenComplete((result, ex) -> {
                    try {
                        if (ex != null) {
                            WSMessage err = new WSMessage();
                            err.type = "execution-error";
                            err.payload = Map.of("error", ex.getMessage());
                            session.sendMessage(new TextMessage(mapper.writeValueAsString(err)));
                        } else {
                            WSMessage res = new WSMessage();
                            res.type = "execution-result";
                            res.roomId = msg.roomId;
                            res.payload = result; // result is Map<String,Object>
                            // send to requester
                            session.sendMessage(new TextMessage(mapper.writeValueAsString(res)));
                            // optionally broadcast to others in the room
                            broadcastToRoomExceptSender(session, msg.roomId, res);
                        }
                    } catch (IOException e) {
                        LOG.error("Failed to send exec result", e);
                    }
                });
    }

    private void sendRoomSnapshot(WebSocketSession session, String roomId) throws IOException {
        Room r = rooms.get(roomId);
        WSMessage snap = new WSMessage();
        snap.type = "room-snapshot";
        snap.roomId = roomId;
        if (r != null) {
            snap.code = r.getCode();
            snap.languageId = r.getLanguageId();
        }
        session.sendMessage(new TextMessage(mapper.writeValueAsString(snap)));
    }

    private void broadcastToRoomExceptSender(WebSocketSession sender, String roomId, WSMessage message) {
        Room r = rooms.get(roomId);
        if (r == null) return;
        for (String sid : r.getSessions()) {
            if (sid.equals(sender.getId())) continue;
            WebSocketSession s = sessions.get(sid);
            if (s != null && s.isOpen()) {
                try {
                    s.sendMessage(new TextMessage(mapper.writeValueAsString(message)));
                } catch (IOException e) {
                    LOG.warn("Failed to send message to {}", sid, e);
                }
            }
        }
    }

    private void sendError(WebSocketSession session, String err) throws IOException {
        WSMessage m = new WSMessage();
        m.type = "error";
        m.payload = Map.of("message", err);
        session.sendMessage(new TextMessage(mapper.writeValueAsString(m)));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
        // remove session from any rooms
        rooms.values().forEach(r -> r.getSessions().remove(session.getId()));
        LOG.info("WS closed: {} status {}", session.getId(), status);
    }
}
