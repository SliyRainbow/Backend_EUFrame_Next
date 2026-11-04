package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.in.RevealGameDownloadLinkUseCase;
import com.eypasoft.euframe.content.application.port.out.GameDownloadLinkReader;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class GameDownloadLinkQueryService implements RevealGameDownloadLinkUseCase {

    private final GameDownloadLinkReader links;

    public GameDownloadLinkQueryService(GameDownloadLinkReader links) {
        this.links = links;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RevealedLink> reveal(long linkId, long viewerId, ContentRating viewerRating) {
        if (linkId <= 0 || viewerId <= 0) return Optional.empty();
        return links.findRevealable(linkId, viewerId, viewerRating)
                .map(link -> new RevealedLink(link.articleId(), link.url(), link.extractionCode()));
    }
}
