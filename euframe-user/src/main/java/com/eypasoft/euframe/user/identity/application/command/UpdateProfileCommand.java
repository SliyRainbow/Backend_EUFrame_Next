package com.eypasoft.euframe.user.identity.application.command;

import java.time.LocalDate;

/** Input to the identity use case; HTTP validation belongs to the inbound adapter. */
public record UpdateProfileCommand(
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
    @Override public String toString() { return "UpdateProfileCommand"; }
}
