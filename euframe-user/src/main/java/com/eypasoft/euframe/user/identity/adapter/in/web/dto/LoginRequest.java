package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import com.eypasoft.euframe.user.identity.application.command.PasswordLoginCommand;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class LoginRequest {
    @NotBlank(message = "账号不能为空")
    @Size(max = 100, message = "账号长度不合法")
    private String account; // 可以是用户名或邮箱

    @NotBlank(message = "密码不能为空")
    @Size(min = 6, max = 100, message = "密码长度需在 6-100 位之间")
    private String password;

    public PasswordLoginCommand toCommand() {
        return new PasswordLoginCommand(account, password);
    }
}
