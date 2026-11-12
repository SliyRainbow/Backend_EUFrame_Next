package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import lombok.Data;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

@Data
public class LoginResponse {
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private Long id;
    private String username;
    private String nickname;
    private String avatar;
    public static LoginResponse from(com.eypasoft.euframe.user.identity.application.query.AccountSummary summary) {
        LoginResponse response = new LoginResponse();
        response.setId(summary.id());
        response.setUsername(summary.username());
        response.setNickname(summary.nickname());
        response.setAvatar(summary.avatar());
        return response;
    }
}
