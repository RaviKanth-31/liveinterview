package com.example.Livecode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class WSMessage {
    public String type;       // e.g., "join", "code-change", "cursor", "run", "exec-result"
    public String roomId;
    public String sessionId;  // client session id / user id
    public String username;
    public String role;       // interviewer | candidate
    public String code;
    public Integer languageId;
    public String stdin;
    public String token;      // for judge0 submission token or return
    public Object payload;    // flexible field
}
