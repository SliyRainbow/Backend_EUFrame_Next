package com.eypasoft.euframe.message.realtime;

import tools.jackson.databind.JsonNode;

import java.util.UUID;

public record RealtimeEvent(UUID eventId, String eventType, JsonNode payload) { }
