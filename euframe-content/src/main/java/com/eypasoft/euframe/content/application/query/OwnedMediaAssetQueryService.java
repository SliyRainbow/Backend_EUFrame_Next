package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.GetOwnedMediaAssetsUseCase;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class OwnedMediaAssetQueryService implements GetOwnedMediaAssetsUseCase {
    private static final String CURSOR_VERSION = "1";
    private static final int MAX_CURSOR_LENGTH = 256;
    private static final int MAX_CURSOR_PAYLOAD_LENGTH = 128;
    private static final int MAX_LOOKUP_IDS = 100;
    private static final Pattern BASE64_URL = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern DECIMAL_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private final OwnedMediaAssetReader reader;

    public OwnedMediaAssetQueryService(OwnedMediaAssetReader reader) {
        this.reader = reader;
    }

    @Override
    @Transactional(readOnly = true)
    public MediaAssetCatalogView.Page list(
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status,
            String cursor,
            int size
    ) {
        requireOwner(ownerId);
        if (size < 1 || size > 100) throw new BusinessException("size must be between 1 and 100");
        MediaAssetStatus effectiveStatus = status == null ? MediaAssetStatus.READY : status;
        OwnedMediaAssetReader.Cursor anchor = decodeCursor(cursor, ownerId, kind, effectiveStatus);
        List<OwnedMediaAssetReader.SummaryRow> fetched = reader.findOwned(
                new OwnedMediaAssetReader.Query(ownerId, kind, effectiveStatus, anchor, size + 1));
        boolean hasMore = fetched.size() > size;
        List<OwnedMediaAssetReader.SummaryRow> rows = fetched.subList(0, Math.min(size, fetched.size()));
        List<MediaAssetCatalogView.Summary> items = rows.stream().map(this::summary).toList();
        String nextCursor = hasMore && !rows.isEmpty()
                ? encodeCursor(ownerId, kind, effectiveStatus, rows.getLast())
                : null;
        return new MediaAssetCatalogView.Page(items, nextCursor);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MediaAssetCatalogView.Summary> lookup(long ownerId, List<String> assetIds) {
        requireOwner(ownerId);
        if (assetIds == null || assetIds.isEmpty()) throw new BusinessException("ids must not be empty");
        if (assetIds.size() > MAX_LOOKUP_IDS) throw new BusinessException("ids must contain at most 100 values");

        LinkedHashMap<Long, String> requested = new LinkedHashMap<>();
        for (String assetId : assetIds) {
            if (assetId == null || !DECIMAL_ID.matcher(assetId).matches()) {
                throw new BusinessException("ids must contain positive decimal IDs");
            }
            try {
                requested.putIfAbsent(Long.parseLong(assetId), assetId);
            } catch (NumberFormatException exception) {
                throw new BusinessException("ids contains an out-of-range ID");
            }
        }

        Map<Long, OwnedMediaAssetReader.SummaryRow> found = reader.findOwnedByIds(ownerId, requested.keySet());
        List<MediaAssetCatalogView.Summary> result = new ArrayList<>(found.size());
        for (Long id : requested.keySet()) {
            OwnedMediaAssetReader.SummaryRow row = found.get(id);
            if (row != null) result.add(summary(row));
        }
        return List.copyOf(result);
    }

    private MediaAssetCatalogView.Summary summary(OwnedMediaAssetReader.SummaryRow row) {
        return new MediaAssetCatalogView.Summary(
                Long.toString(row.id()), row.originalFilename(), row.kind(), row.mimeType(), row.byteSize(),
                row.width(), row.height(), row.durationMs(), row.status(), row.createdAt(), previewable(row), row.inUse());
    }

    private static boolean previewable(OwnedMediaAssetReader.SummaryRow row) {
        if (row.status() != MediaAssetStatus.READY || row.mimeType() == null) return false;
        String mimeType = row.mimeType().toLowerCase(Locale.ROOT);
        return switch (row.kind()) {
            case IMAGE -> mimeType.startsWith("image/") && !"image/svg+xml".equals(mimeType);
            case VIDEO -> mimeType.startsWith("video/");
            case AUDIO -> mimeType.startsWith("audio/");
            case SUBTITLE -> "text/vtt".equals(mimeType)
                    || "application/x-subrip".equals(mimeType)
                    || "text/plain".equals(mimeType)
                    || "text/x-ssa".equals(mimeType);
            default -> false;
        };
    }

    private static String encodeCursor(
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status,
            OwnedMediaAssetReader.SummaryRow row
    ) {
        String payload = String.join("|",
                CURSOR_VERSION,
                Long.toString(ownerId),
                kind == null ? "*" : kind.name(),
                status.name(),
                Long.toString(row.createdAt().getEpochSecond()),
                Integer.toString(row.createdAt().getNano()),
                Long.toString(row.id()));
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.US_ASCII));
    }

    private static OwnedMediaAssetReader.Cursor decodeCursor(
            String cursor,
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status
    ) {
        if (cursor == null) return null;
        if (cursor.isEmpty() || cursor.length() > MAX_CURSOR_LENGTH || !BASE64_URL.matcher(cursor).matches()) {
            throw invalidCursor();
        }
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(cursor);
            if (decoded.length == 0 || decoded.length > MAX_CURSOR_PAYLOAD_LENGTH) throw invalidCursor();
            for (byte value : decoded) {
                if (value < 0 || value > 0x7f) throw invalidCursor();
            }
            if (!cursor.equals(Base64.getUrlEncoder().withoutPadding().encodeToString(decoded))) {
                throw invalidCursor();
            }

            String[] parts = new String(decoded, StandardCharsets.US_ASCII).split("\\|", -1);
            String expectedKind = kind == null ? "*" : kind.name();
            if (parts.length != 7
                    || !CURSOR_VERSION.equals(parts[0])
                    || ownerId != Long.parseLong(parts[1])
                    || !expectedKind.equals(parts[2])
                    || !status.name().equals(parts[3])) {
                throw invalidCursor();
            }
            long epochSecond = Long.parseLong(parts[4]);
            int nano = Integer.parseInt(parts[5]);
            long id = Long.parseLong(parts[6]);
            if (nano < 0 || nano > 999_999_999 || id <= 0) throw invalidCursor();
            return new OwnedMediaAssetReader.Cursor(Instant.ofEpochSecond(epochSecond, nano), id);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw invalidCursor();
        }
    }

    private static void requireOwner(long ownerId) {
        if (ownerId <= 0) throw new BusinessException(401, "authentication required");
    }

    private static BusinessException invalidCursor() {
        return new BusinessException("invalid media asset cursor");
    }
}
