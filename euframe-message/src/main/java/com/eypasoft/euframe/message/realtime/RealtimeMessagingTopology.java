package com.eypasoft.euframe.message.realtime;

public final class RealtimeMessagingTopology {
    public static final String EXCHANGE = "euframe.realtime.events";
    public static final String QUEUE = "euframe.realtime.dispatch";
    public static final String ROUTING_KEY = "realtime.event";
    public static final String DEAD_LETTER_EXCHANGE = "euframe.realtime.dlx";
    public static final String DEAD_LETTER_QUEUE = "euframe.realtime.dlq";
    public static final String DEAD_LETTER_ROUTING_KEY = "realtime.dead";

    private RealtimeMessagingTopology() { }
}
