package com.eypasoft.euframe.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.File;
import java.net.URI;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {
    private static final Logger log = LoggerFactory.getLogger(WebMvcConfig.class);

    private final String uploadPath;
    private final String urlPrefix;

    public WebMvcConfig(
            @Value("${app.upload.path}") String uploadPath,
            @Value("${app.upload.url-prefix}") String urlPrefix
    ) {
        this.uploadPath = uploadPath;
        this.urlPrefix = urlPrefix;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        File dir = new File(uploadPath);
        String localPath = dir.getAbsolutePath();
        if (!localPath.endsWith(File.separator)) {
            localPath += File.separator;
        }
        String pathPattern = getPathFromUrl(urlPrefix);
        if (!pathPattern.endsWith("/")) {
            pathPattern += "/";
        }
        registry.addResourceHandler(pathPattern + "**")
                .addResourceLocations("file:" + localPath);

        log.info("Static resource mapping enabled: {}** -> {}", pathPattern, localPath);
    }
    private String getPathFromUrl(String url) {
        try {
            URI uri = new URI(url);
            String path = uri.getPath();
            return (path == null || path.isEmpty()) ? "/" : path;
        } catch (Exception e) {
            return url;
        }
    }
}
