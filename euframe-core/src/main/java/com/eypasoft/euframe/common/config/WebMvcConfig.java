package com.eypasoft.euframe.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import java.io.File;
import java.net.URI;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Value("${app.upload.path}")
    private String uploadPath;

    @Value("${app.upload.url-prefix}")
    private String urlPrefix;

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

        System.out.println("静态资源映射已启用: " + pathPattern + "** -> " + localPath);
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
