package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.identity.application.AccountEmailService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 更换账号邮箱：验证码发到新地址，确认时还要当前密码。 */
@RestController
@RequestMapping("/api/v1/me/email")
public class AccountEmailController {

    private final AccountEmailService emails;
    private final RateLimiter rateLimiter;

    public AccountEmailController(AccountEmailService emails, RateLimiter rateLimiter) {
        this.emails = emails;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/code")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sendCode(@Valid @RequestBody CodeRequest request, @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = requireUser(user);
        if (!rateLimiter.tryAcquire("auth:email-change-code:user:" + userId, 10, 3600)) {
            throw new BusinessException(429, "获取验证码过于频繁，请稍后再试");
        }
        emails.sendCode(userId, request.email());
    }

    /** 这里要核对当前密码：与修改密码同样限流，挡住借会话猜密码 */
    @PostMapping(produces = "application/json")
    public ApiData<Map<String, String>> change(@Valid @RequestBody ChangeRequest request, @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = requireUser(user);
        if (!rateLimiter.tryAcquire("auth:email-change:user:" + userId, 5, 3600)) {
            throw new BusinessException(429, "尝试过于频繁，请稍后再试");
        }
        String email = emails.change(userId, request.email(), request.code(), request.password());
        return new ApiData<>(Map.of("email", email));
    }

    private static long requireUser(AuthenticatedUser user) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "请先登录");
        return user.getId();
    }

    public record CodeRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") @Size(max = 100, message = "邮箱过长") String email
    ) { }

    public record ChangeRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") @Size(max = 100, message = "邮箱过长") String email,
            @NotBlank(message = "请输入验证码") @Size(max = 20, message = "验证码格式不正确") String code,
            @NotBlank(message = "请输入当前密码") @Size(max = 64, message = "密码长度不超过 64 位") String password
    ) { }
}
