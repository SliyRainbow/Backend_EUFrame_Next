package com.eypasoft.euframe.user.developer.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Credential;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Application;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/me/applications")
public class DeveloperApplicationController {
    private final ManageDeveloperApplications applications;

    public DeveloperApplicationController(ManageDeveloperApplications applications) {
        this.applications = applications;
    }

    public record Registration(@NotBlank @Size(max = 80) String name) { }

    @GetMapping(produces = "application/json")
    public ApiData<List<Application>> list(@AuthenticationPrincipal AuthenticatedUser owner) {
        return new ApiData<>(applications.list(owner.getId()));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<Credential>> register(@AuthenticationPrincipal AuthenticatedUser owner, @Valid @RequestBody Registration request) {
        var credential = applications.register(owner.getId(), request.name());
        return ResponseEntity.created(URI.create("/api/v1/me/applications/" + credential.clientId())).cacheControl(CacheControl.noStore())
                .body(new ApiData<>(credential));
    }

    @PostMapping(value = "/{clientId}/secret", produces = "application/json")
    public ResponseEntity<ApiData<Credential>> rotate(@AuthenticationPrincipal AuthenticatedUser owner, @PathVariable UUID clientId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ApiData<>(applications.rotate(owner.getId(), clientId)));
    }

    @DeleteMapping("/{clientId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser owner, @PathVariable UUID clientId) {
        applications.delete(owner.getId(), clientId);
        return ResponseEntity.noContent().build();
    }
}
