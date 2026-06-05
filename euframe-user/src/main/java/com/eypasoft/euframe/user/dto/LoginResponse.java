package com.eypasoft.euframe.user.dto;

import lombok.Data;

@Data
public class LoginResponse {
    private String token;
    private Long id;
    private String username;
    private String nickname;
    private String avatar;
}