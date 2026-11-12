package com.eypasoft.euframe.user.identity.domain;

import lombok.Getter;
import lombok.Setter;
import java.time.Instant;
import java.time.LocalDate;

/** Account state used by identity use cases; contains no persistence or transport metadata. */
@Getter
@Setter
public class IdentityAccount {
    private Long id;
    private String username;
    private String email;
    private String phone;
    private String password;
    private String nickname;
    private String avatar;
    private String banner;
    private String bio;
    private String ipLocation;
    private String qqId;
    private LocalDate birthday;
    private String gender;
    private String race;
    private String privacy;
    private String location;
    private String role;
    private Integer status;
    private Long tokenVersion;
    private Instant createdAt;
    private Instant updatedAt;
    private Long version;

    public void bumpTokenVersion() {
        tokenVersion = (tokenVersion == null ? 0L : tokenVersion) + 1L;
    }
}
