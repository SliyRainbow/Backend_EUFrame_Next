package com.eypasoft.euframe.interaction.application.port.out;

/** Cross-module policy port. The server composition root supplies the content adapter. */
public interface ArticleInteractionAccessPort {
    boolean canInteract(long articleId, Long actorId);
}
