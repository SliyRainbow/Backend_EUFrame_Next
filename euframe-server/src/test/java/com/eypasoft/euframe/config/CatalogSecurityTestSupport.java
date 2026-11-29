package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.security.WebSocketOrigins;
import com.eypasoft.euframe.user.api.ApplicationTokenAccess;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.mockito.Mockito.mock;

/** The existing MVC security slices exercise user sessions without a developer application database. */
@TestConfiguration(proxyBeanMethods = false)
@Import(WebSocketOrigins.class)
class CatalogSecurityTestSupport {
    @Bean ApplicationTokenAccess developerApplications() { return mock(ApplicationTokenAccess.class); }
}
