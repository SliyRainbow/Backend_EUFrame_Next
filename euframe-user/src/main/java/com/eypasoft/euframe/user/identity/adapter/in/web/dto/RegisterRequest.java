package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import com.eypasoft.euframe.user.identity.application.command.RegisterAccountCommand;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RegisterRequest {
    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 30, message = "用户名长度需在 3-30 位之间")
    @Pattern(regexp = "^[A-Za-z0-9_\\-]+$", message = "用户名仅支持字母、数字、下划线、短横线")
    private String username;

    @Size(max = 30, message = "昵称不能超过 30 个字符")
    private String nickname;

    @NotBlank(message = "邮箱不能为空")
    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱过长")
    private String email;

    @NotBlank(message = "密码不能为空")
    @Size(min = 8, max = 64, message = "密码长度需在 8-64 位之间")
    private String password;

    // Whether a code is required is determined by the site's registration policy.
    @Size(max = 20, message = "验证码格式不正确")
    private String code;

    public RegisterAccountCommand toCommand() {
        return new RegisterAccountCommand(username, nickname, email, password, code);
    }
}
