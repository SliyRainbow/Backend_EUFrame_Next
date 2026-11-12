package com.eypasoft.euframe.message.chat.application.command;

/** Client correlation identifies an optimistic UI echo and is not a persisted message identity. */
public record SendPrivateMessage(Long receiverId, String content, String clientId) { }
