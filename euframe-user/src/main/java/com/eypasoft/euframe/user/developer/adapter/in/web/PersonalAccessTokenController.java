package com.eypasoft.euframe.user.developer.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.developer.application.port.in.ManagePersonalAccessTokens;
import com.eypasoft.euframe.user.developer.application.port.in.ManagePersonalAccessTokens.IssueCommand;
import com.eypasoft.euframe.user.developer.application.port.in.ManagePersonalAccessTokens.IssuedPersonalToken;
import com.eypasoft.euframe.user.developer.application.port.in.ManagePersonalAccessTokens.PersonalToken;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/**
 * 用户个人访问令牌（PAT）管理控制器。
 *
 * <p>仅允许官方第一方网页 Cookie 会话访问，禁止外部 {@code Bearer} 令牌递归签发或吊销长期凭证。</p>
 */
@RestController
@RequestMapping("/api/v1/me/tokens")
@Validated
public class PersonalAccessTokenController {

    private final ManagePersonalAccessTokens tokens;

    public PersonalAccessTokenController(ManagePersonalAccessTokens tokens) {
        this.tokens = tokens;
    }

    public record IssueTokenRequest(
            @NotBlank(message = "令牌名称不能为空") @Size(max = 80, message = "令牌名称不能超过 80 个字符") String name,
            @NotNull(message = "请选择令牌有效期") @Min(1) @Max(365) Integer expiresInDays
    ) { }

    @GetMapping(produces = "application/json")
    public ApiData<List<PersonalToken>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(tokens.list(user.getId()));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<IssuedPersonalToken>> issue(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody IssueTokenRequest request
    ) {
        IssuedPersonalToken issued = tokens.issue(user.getId(), new IssueCommand(request.name(), request.expiresInDays()));
        return ResponseEntity.created(URI.create("/api/v1/me/tokens/" + issued.id()))
                .cacheControl(CacheControl.noStore())
                .body(new ApiData<>(issued));
    }

    @DeleteMapping("/{tokenId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> revoke(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable @Positive long tokenId
    ) {
        tokens.revoke(user.getId(), tokenId);
        return ResponseEntity.noContent().build();
    }
}
