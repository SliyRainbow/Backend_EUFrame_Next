package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.application.port.out.UserPrivacyPersistencePort;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacyChange;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings.DirectMessagePolicy;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings.ProfileVisibility;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcUserPrivacyAdapter implements UserPrivacyPersistencePort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcUserPrivacyAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UserPrivacySettings> find(long ownerId) {
        return jdbc.query("""
                SELECT COALESCE(p.following_list_public,true) AS following_list_public,
                       COALESCE(p.follower_list_public,true) AS follower_list_public,
                       COALESCE(p.birthday_public,false) AS birthday_public,
                       CASE WHEN COALESCE(p.direct_message_policy,'ALL') IN ('ALL','FOLLOWING_ONLY','MUTUAL_FOLLOW','NONE')
                            THEN COALESCE(p.direct_message_policy,'ALL') ELSE 'ALL' END AS direct_message_policy,
                       CASE WHEN COALESCE(u.privacy,'PUBLIC') IN ('PUBLIC','FRIENDS','PRIVATE')
                            THEN COALESCE(u.privacy,'PUBLIC') ELSE 'PRIVATE' END AS profile_visibility
                FROM identity.user_account u
                LEFT JOIN identity.user_privacy_settings p ON p.user_id=u.id
                WHERE u.id=:ownerId AND u.status=1
                """, Map.of("ownerId", ownerId), (rs, index) -> new UserPrivacySettings(
                rs.getBoolean("following_list_public"),
                rs.getBoolean("follower_list_public"),
                rs.getBoolean("birthday_public"),
                ProfileVisibility.valueOf(rs.getString("profile_visibility")),
                DirectMessagePolicy.valueOf(rs.getString("direct_message_policy")))).stream().findFirst();
    }

    @Override
    public void update(long ownerId, UserPrivacyChange change) {
        // Account row first, matching profile-update lock order and preserving JPA optimistic locking.
        jdbc.queryForObject("SELECT id FROM identity.user_account WHERE id=:ownerId FOR UPDATE", Map.of("ownerId", ownerId), Long.class);
        if (change.profileVisibility() != null) {
            jdbc.update("""
                    UPDATE identity.user_account SET privacy=:privacy, version=version+1, updated_at=CURRENT_TIMESTAMP
                    WHERE id=:ownerId
                    """, Map.of("ownerId", ownerId, "privacy", change.profileVisibility().name()));
        }
        if (change.followingListPublic() == null
                && change.followerListPublic() == null
                && change.birthdayPublic() == null
                && change.directMessagePolicy() == null) {
            return;
        }
        var values = new MapSqlParameterSource("ownerId", ownerId)
                .addValue("following", change.followingListPublic(), Types.BOOLEAN)
                .addValue("followers", change.followerListPublic(), Types.BOOLEAN)
                .addValue("birthday", change.birthdayPublic(), Types.BOOLEAN)
                .addValue("dmPolicy", change.directMessagePolicy() == null ? null : change.directMessagePolicy().name(), Types.VARCHAR);
        jdbc.update("""
                INSERT INTO identity.user_privacy_settings(user_id,following_list_public,follower_list_public,birthday_public,direct_message_policy)
                VALUES (:ownerId,COALESCE(:following,true),COALESCE(:followers,true),COALESCE(:birthday,false),COALESCE(:dmPolicy,'ALL'))
                ON CONFLICT (user_id) DO UPDATE
                SET following_list_public=COALESCE(:following,identity.user_privacy_settings.following_list_public),
                    follower_list_public=COALESCE(:followers,identity.user_privacy_settings.follower_list_public),
                    birthday_public=COALESCE(:birthday,identity.user_privacy_settings.birthday_public),
                    direct_message_policy=COALESCE(:dmPolicy,identity.user_privacy_settings.direct_message_policy),
                    updated_at=CURRENT_TIMESTAMP
                """, values);
    }
}
