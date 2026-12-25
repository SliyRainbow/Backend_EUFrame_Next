package com.eypasoft.euframe.user.identity.application.privacy;

/** Null means unchanged so independent switches cannot overwrite one another. */
public record UserPrivacyChange(
        Boolean followingListPublic,
        Boolean followerListPublic,
        Boolean birthdayPublic,
        UserPrivacySettings.ProfileVisibility profileVisibility,
        UserPrivacySettings.DirectMessagePolicy directMessagePolicy
) {
    public boolean isEmpty() {
        return followingListPublic == null
                && followerListPublic == null
                && birthdayPublic == null
                && profileVisibility == null
                && directMessagePolicy == null;
    }
}
