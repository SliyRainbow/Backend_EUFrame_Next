package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.objectstorage.StorageLocationUsage;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

@Repository
public class JdbcStorageLocationUsage implements StorageLocationUsage {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcStorageLocationUsage(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isReferenced(String locationCode) {
        Boolean referenced = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM content.media_asset WHERE storage_location_code=:code)
                    OR EXISTS(SELECT 1 FROM content.media_upload_session WHERE storage_location_code=:code)
                """, Map.of("code", locationCode), Boolean.class);
        return Boolean.TRUE.equals(referenced);
    }
}
