package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.security.WebSocketOrigins;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

/** Shared MVC security slice support providing WebSocket origin validation without full persistence wiring. */
@TestConfiguration(proxyBeanMethods = false)
@Import(WebSocketOrigins.class)
class CatalogSecurityTestSupport {
}
