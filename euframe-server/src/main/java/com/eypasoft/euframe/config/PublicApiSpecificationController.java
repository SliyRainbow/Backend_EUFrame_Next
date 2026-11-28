package com.eypasoft.euframe.config;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Stable public contract shipped with the service even when interactive framework documentation is disabled. */
@RestController
public class PublicApiSpecificationController {
    @GetMapping(value = "/api/v1/openapi.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public Resource specification() {
        return new ClassPathResource("api/public-v1.openapi.json");
    }
}
