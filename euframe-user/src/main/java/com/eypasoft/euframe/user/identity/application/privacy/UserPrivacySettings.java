package com.eypasoft.euframe.user.identity.application.privacy;

/** Account-owned disclosure and direct-message governance settings; collection visibility remains in the collection domain. */
public record UserPrivacySettings(
        boolean followingListPublic,
        boolean followerListPublic,
        boolean birthdayPublic,
        ProfileVisibility profileVisibility,
        DirectMessagePolicy directMessagePolicy
) {
    public enum ProfileVisibility { PUBLIC, FRIENDS, PRIVATE }

    public enum DirectMessagePolicy { ALL, FOLLOWING_ONLY, MUTUAL_FOLLOW, NONE }

    public UserPrivacySettings {
        if (directMessagePolicy == null) {
            directMessagePolicy = DirectMessagePolicy.ALL;
        }
    }

    public UserPrivacySettings(
            boolean followingListPublic,
            boolean followerListPublic,
            boolean birthdayPublic,
            ProfileVisibility profileVisibility
    ) {
        this(followingListPublic, followerListPublic, birthdayPublic, profileVisibility, DirectMessagePolicy.ALL);
    }
}
