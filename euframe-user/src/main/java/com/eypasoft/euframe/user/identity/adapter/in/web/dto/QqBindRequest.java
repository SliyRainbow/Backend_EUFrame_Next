package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class QqBindRequest {
    @NotBlank private String ticket;
    @NotBlank private String account;
    @NotBlank private String password;
}
