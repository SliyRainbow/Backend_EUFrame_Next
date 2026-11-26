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
    private final ContentBodyAccessService access;
    private final ContentAccessPolicy policy;

    public GameDownloadLinkQueryService(GameDownloadLinkReader links, ContentBodyAccessService access, ContentAccessPolicy policy) {
        this.links = links;
        this.access = access;
        this.policy = policy;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RevealedLink> reveal(long linkId, long viewerId, ContentRating viewerRating) {
        if (linkId <= 0 || viewerId <= 0) return Optional.empty();
        return links.findRevealable(linkId, viewerId, viewerRating)
                .filter(link -> link.authorId() == viewerId || policy.canRead(link.articleId(), viewerId))
                .filter(link -> link.downloadPolicy().permits(access.grants(link.articleId(), link.authorId(), viewerId,
                        link.downloadPolicy().requirements())))
                .map(link -> new RevealedLink(link.articleId(), link.url(), link.extractionCode()));
    }
}
