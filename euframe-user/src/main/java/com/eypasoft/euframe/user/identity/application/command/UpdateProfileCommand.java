package com.eypasoft.euframe.user.identity.application.command;

import java.time.LocalDate;

/** 个人资料更新用例入参。 */
public record UpdateProfileCommand(
        String username,
        String nickname,
        String avatar,
        String banner,
        String bio,
        String qqId,
        LocalDate birthday,
        String gender,
        String race,
        String privacy,
        String location,
        String oldPassword,
        String newPassword
) {
    public UpdateProfileCommand(
            String nickname,
            String avatar,
            String banner,
            String bio,
            String qqId,
            LocalDate birthday,
            String gender,
            String race,
            String privacy,
            String location,
            String oldPassword,
            String newPassword
    ) {
        this(null, nickname, avatar, banner, bio, qqId, birthday, gender, race, privacy, location, oldPassword, newPassword);
    }

    @Override
    public String toString() {
        return "UpdateProfileCommand";
    }
}
