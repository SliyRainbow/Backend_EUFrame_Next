package com.eypasoft.euframe.message.realtime;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

public record RealtimeEvent(UUID eventId, String eventType, JsonNode payload) { }
