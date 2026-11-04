package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.identity.application.PasswordRecoveryService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 找回密码：先往绑定的邮箱发验证码，再凭验证码设新密码。都是没登录的人用，按 IP 限流。
 * 设好新密码后不自动登录：所有旧会话都已作废，让人用新密码走一遍登录。
 */
@RestController
@RequestMapping("/api/auth/password-reset")
public class PasswordRecoveryController {

    private final PasswordRecoveryService recovery;
    private final RateLimiter rateLimiter;
    private final ClientIpResolver clientIpResolver;

    public PasswordRecoveryController(PasswordRecoveryService recovery, RateLimiter rateLimiter, ClientIpResolver clientIpResolver) {
        this.recovery = recovery;
        this.rateLimiter = rateLimiter;
        this.clientIpResolver = clientIpResolver;
    }

    /** 不论这个邮箱有没有注册，回应都一样 */
    @PostMapping("/email-code")
    public Result<Void> sendCode(@Valid @RequestBody CodeRequest request, HttpServletRequest httpRequest) {
        if (!rateLimiter.tryAcquire("auth:reset-code:ip:" + clientIpResolver.resolve(httpRequest), 10, 3600)) {
            throw new BusinessException(429, "获取验证码过于频繁，请稍后再试");
        }
        recovery.sendCode(request.email());
        return Result.success(null, "如果这个邮箱绑定了账号，验证码已经发过去了");
    }

    /** 每张码最多试五次；这里再按 IP 限一道，防止换着邮箱批量试 */
    @PostMapping
    public Result<Void> reset(@Valid @RequestBody ResetRequest request, HttpServletRequest httpRequest) {
        if (!rateLimiter.tryAcquire("auth:reset:ip:" + clientIpResolver.resolve(httpRequest), 20, 3600)) {
            throw new BusinessException(429, "尝试过于频繁，请稍后再试");
        }
        recovery.reset(request.email(), request.code(), request.password());
        return Result.success(null, "密码已重设，请用新密码登录");
    }

    public record CodeRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") @Size(max = 100, message = "邮箱过长") String email
    ) { }

    public record ResetRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") @Size(max = 100, message = "邮箱过长") String email,
            @NotBlank(message = "请输入验证码") @Size(max = 20, message = "验证码格式不正确") String code,
            @NotBlank(message = "请输入新密码") @Size(max = 64, message = "密码长度不超过 64 位") String password
    ) { }
}
