package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.MediaObjectRegistrationQuery;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;

@Repository
public class JdbcMediaObjectRegistrationQuery implements MediaObjectRegistrationQuery {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcMediaObjectRegistrationQuery(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    @Transactional(readOnly = true)
    public boolean isRegistered(String locationCode, String providerObjectId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM content.media_asset
                    WHERE storage_location_code = :location AND provider_object_id = :object)
                """, Map.of("location", locationCode, "object", providerObjectId), Boolean.class));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isUploadAbandoned(String locationCode, String providerUploadId) {
        return !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM content.media_upload_session s
                    WHERE storage_location_code=:location AND provider_upload_id=:upload
                      AND (status IN ('CREATED','UPLOADING','UPLOADED','COMPLETING')
                        OR EXISTS(SELECT 1 FROM content.media_upload_work w WHERE w.session_id=s.session_id)))
                """, Map.of("location", locationCode, "upload", providerUploadId), Boolean.class));
    }
}
