package com.securepay.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;

/**
 * Serves the built React app from SECUREPAY_STATIC_DIR (set in the all-in-one Docker image), so the frontend and
 * the API share one origin. Unknown paths outside /api fall back to index.html, so client-side routes such as
 * /app/payments survive a page reload. Without SECUREPAY_STATIC_DIR nothing changes (Vite serves the UI in dev).
 */
@Configuration
public class SpaConfig implements WebMvcConfigurer {

    private final String staticDir;

    public SpaConfig(@Value("${SECUREPAY_STATIC_DIR:}") String staticDir) {
        this.staticDir = staticDir;
    }

    /** The resource handler never sees "/" (an empty path), so the root is forwarded explicitly. */
    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        if (!staticDir.isBlank()) registry.addViewController("/").setViewName("forward:/index.html");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (staticDir.isBlank()) return;
        String location = "file:" + (staticDir.endsWith("/") ? staticDir : staticDir + "/");
        registry.addResourceHandler("/**")
                .addResourceLocations(location)
                .resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String path, Resource location) throws IOException {
                        Resource found = location.createRelative(path);
                        if (found.exists() && found.isReadable()) return found;
                        if (path.startsWith("api/") || path.startsWith("actuator/") || path.contains(".")) return null;
                        return new FileSystemResource(staticDir + "/index.html");
                    }
                });
    }
}
