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
}
