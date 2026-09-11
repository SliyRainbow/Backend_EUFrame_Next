package com.eypasoft.euframe.message.chat.adapter.in.web.dto;

import java.util.List;

public record MessageHistoryPageDTO(
        List<ChatMessageDTO> list,
        int page,
        int size,
        long total,
        boolean hasMore
) {
}
