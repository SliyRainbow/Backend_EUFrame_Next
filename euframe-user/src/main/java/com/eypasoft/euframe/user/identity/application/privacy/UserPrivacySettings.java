package com.eypasoft.euframe.user.identity.application.privacy;

/** Account-owned disclosure settings; collection visibility remains in the collection domain. */
public record UserPrivacySettings(
        boolean followingListPublic,
        boolean followerListPublic,
        boolean birthdayPublic,
        ProfileVisibility profileVisibility
) {
    public enum ProfileVisibility { PUBLIC, FRIENDS, PRIVATE }
}
