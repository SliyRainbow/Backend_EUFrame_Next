package com.eypasoft.euframe.user.developer.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations;
import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations.AuthorizationPrompt;
import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations.AuthorizedApplication;
import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations.DecisionCommand;
import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations.DecisionResult;
import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations.InspectQuery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * OAuth 2.0 授权同意页参数预审、用户授权决策及已授权应用撤销控制器（仅限第一方网页 Cookie 会话）。
 */
@RestController
@RequestMapping("/api/v1/me/authorizations")
public class OAuthAuthorizationController {

    private final ManageOAuthAuthorizations authorizations;

    public OAuthAuthorizationController(ManageOAuthAuthorizations authorizations) {
        this.authorizations = authorizations;
    }

    public record DecisionRequest(
            @NotNull(message = "缺少应用标识") UUID clientId,
            @NotBlank(message = "缺少回调地址") @Size(max = 512) String redirectUri,
            @NotBlank(message = "缺少响应类型") @Size(max = 32) String responseType,
            @NotBlank(message = "缺少 PKCE 挑战值") @Size(max = 128) String codeChallenge,
            @NotBlank(message = "缺少 PKCE 算法") @Size(max = 16) String codeChallengeMethod,
            @Size(max = 512) String state,
            @NotNull(message = "请确认是否同意授权") Boolean approved
    ) { }

    @GetMapping(produces = "application/json")
    public ApiData<List<AuthorizedApplication>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(authorizations.listAuthorized(user.getId()));
    }

    @GetMapping(value = "/requests", produces = "application/json")
    public ResponseEntity<ApiData<AuthorizationPrompt>> inspect(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam UUID clientId,
            @RequestParam String redirectUri,
            @RequestParam(defaultValue = "code") String responseType,
            @RequestParam String codeChallenge,
            @RequestParam(defaultValue = "S256") String codeChallengeMethod
    ) {
        AuthorizationPrompt prompt = authorizations.inspect(
                user.getId(),
                new InspectQuery(clientId, redirectUri, responseType, codeChallenge, codeChallengeMethod));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ApiData<>(prompt));
    }

    @PostMapping(produces = "application/json")
    public ResponseEntity<ApiData<DecisionResult>> decide(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody DecisionRequest request
    ) {
        DecisionResult result = authorizations.decide(
                user.getId(),
                new DecisionCommand(
                        request.clientId(),
                        request.redirectUri(),
                        request.responseType(),
                        request.codeChallenge(),
                        request.codeChallengeMethod(),
                        request.state(),
                        request.approved()));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ApiData<>(result));
    }

    @DeleteMapping("/{clientId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> revoke(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID clientId
    ) {
        authorizations.revokeAuthorization(user.getId(), clientId);
        return ResponseEntity.noContent().build();
    }
}
