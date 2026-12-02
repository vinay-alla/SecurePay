package com.securepay.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Hosting platforms (Render, Heroku, Railway) hand out the database as one DATABASE_URL in the form
 * postgres://user:password@host:port/database. Spring wants a JDBC URL plus separate credentials, so this
 * translates it. DB_URL / DB_USERNAME / DB_PASSWORD still win when they are set.
 */
public class DatabaseUrlConfig implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        String url = env.getProperty("DATABASE_URL");
        if (url == null || url.isBlank() || env.getProperty("DB_URL") != null) return;
        Map<String, Object> props = parse(url);
        if (!props.isEmpty()) env.getPropertySources().addFirst(new MapPropertySource("databaseUrl", props));
    }

    static Map<String, Object> parse(String databaseUrl) {
        Map<String, Object> out = new HashMap<>();
        if (!databaseUrl.startsWith("postgres://") && !databaseUrl.startsWith("postgresql://")) return out;
        URI uri = URI.create(databaseUrl.replaceFirst("^postgres(ql)?://", "http://"));
        int port = uri.getPort() == -1 ? 5432 : uri.getPort();
        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        out.put("spring.datasource.url", "jdbc:postgresql://" + uri.getHost() + ":" + port + uri.getRawPath() + query);
        String userInfo = uri.getRawUserInfo();
        if (userInfo != null) {
            int colon = userInfo.indexOf(':');
            out.put("spring.datasource.username", decode(colon < 0 ? userInfo : userInfo.substring(0, colon)));
            if (colon >= 0) out.put("spring.datasource.password", decode(userInfo.substring(colon + 1)));
        }
        return out;
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }
}
