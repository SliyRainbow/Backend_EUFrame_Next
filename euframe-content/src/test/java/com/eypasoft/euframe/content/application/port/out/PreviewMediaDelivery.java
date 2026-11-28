package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaAsset;

import java.util.Optional;
import java.util.function.Function;

/** Delivery port for query tests: every asset previews at the URL given; nothing goes through the gateway. */
public final class PreviewMediaDelivery implements MediaDeliveryPort {

    private final Function<MediaAsset, AccessGrant> previews;

    private PreviewMediaDelivery(Function<MediaAsset, AccessGrant> previews) {
        this.previews = previews;
    }

    public static MediaDeliveryPort of(Function<MediaAsset, AccessGrant> previews) {
        return new PreviewMediaDelivery(previews);
    }

    @Override
    public AccessGrant preview(MediaAsset asset) {
        return previews.apply(asset);
    }

    @Override
    public Optional<AccessGrant> directRead(MediaAsset asset, Disposition disposition) { return Optional.empty(); }

    @Override
    public boolean deliversThroughGateway(MediaAsset asset) {
        return false;
    }

    @Override
    public AccessGrant gatewayLink(MediaAsset asset, Disposition disposition, BrowserSession session, Exposure exposure) {
        throw new UnsupportedOperationException("query tests never issue gateway links");
    }

    @Override
    public Optional<String> sessionCookieDomain() {
        return Optional.empty();
    }

}
