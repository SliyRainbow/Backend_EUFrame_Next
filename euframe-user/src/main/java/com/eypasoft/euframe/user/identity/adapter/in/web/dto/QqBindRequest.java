package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class QqBindRequest {
    @NotBlank
    @Pattern(regexp = "[a-f0-9]{64}")
    private String ticket;

    @NotBlank
    @Size(max = 100)
    private String account;

    @NotBlank
    @Size(min = 6, max = 100)
    private String password;
}
