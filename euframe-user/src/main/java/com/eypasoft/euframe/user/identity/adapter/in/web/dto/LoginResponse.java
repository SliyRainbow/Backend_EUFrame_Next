package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import lombok.Data;

@Data
public class LoginResponse {
    private Long id;
    private String username;
    private String nickname;
    private String avatar;
}