package com.eypasoft.euframe.user.developer.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Application;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Credential;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.RegisterCommand;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.UpdateCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

/**
 * 用户自建 OAuth 2.0 开发者应用注册、回调地址维护与密钥轮换控制器（仅限第一方网页 Cookie 会话）。
 */
@RestController
@RequestMapping("/api/v1/me/applications")
public class DeveloperApplicationController {

    private final ManageDeveloperApplications applications;

    public DeveloperApplicationController(ManageDeveloperApplications applications) {
        this.applications = applications;
    }

    public record RegistrationRequest(
            @NotBlank(message = "应用名称不能为空") @Size(max = 80, message = "应用名称不能超过 80 个字符") String name,
            Boolean confidential,
            @NotEmpty(message = "请至少登记一个回调地址") @Size(max = 10, message = "最多可登记 10 个回调地址") List<String> redirectUris
    ) { }

    public record UpdateRequest(
            @NotBlank(message = "应用名称不能为空") @Size(max = 80, message = "应用名称不能超过 80 个字符") String name,
            @NotEmpty(message = "请至少登记一个回调地址") @Size(max = 10, message = "最多可登记 10 个回调地址") List<String> redirectUris
    ) { }

    @GetMapping(produces = "application/json")
    public ApiData<List<Application>> list(@AuthenticationPrincipal AuthenticatedUser owner) {
        return new ApiData<>(applications.list(owner.getId()));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<Credential>> register(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @Valid @RequestBody RegistrationRequest request
    ) {
        boolean confidential = request.confidential() == null || request.confidential();
        Credential credential = applications.register(
                owner.getId(),
                new RegisterCommand(request.name(), confidential, request.redirectUris()));
        return ResponseEntity.created(URI.create("/api/v1/me/applications/" + credential.clientId()))
                .cacheControl(CacheControl.noStore())
                .body(new ApiData<>(credential));
    }

    @PutMapping(value = "/{clientId}", produces = "application/json")
    public ApiData<Application> update(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @PathVariable UUID clientId,
            @Valid @RequestBody UpdateRequest request
    ) {
        return new ApiData<>(applications.update(
                owner.getId(),
                clientId,
                new UpdateCommand(request.name(), request.redirectUris())));
    }

    @PostMapping(value = "/{clientId}/secret", produces = "application/json")
    public ResponseEntity<ApiData<Credential>> rotate(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @PathVariable UUID clientId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ApiData<>(applications.rotate(owner.getId(), clientId)));
    }

    @DeleteMapping("/{clientId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @PathVariable UUID clientId
    ) {
        applications.delete(owner.getId(), clientId);
        return ResponseEntity.noContent().build();
    }
}
