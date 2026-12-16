package com.securepay.config;

import io.micrometer.observation.ObservationPredicate;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.security.SecureRandom;
import java.time.Clock;

@Configuration
public class AppConfig {

    /** Injected everywhere instead of calling Instant.now() directly, so tests can control time. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public SecureRandom secureRandom() {
        return new SecureRandom();
    }

    /** Live streams last for minutes or hours; timing them as requests would ruin the latency charts. */
    @Bean
    public ObservationPredicate skipLiveStreams() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext http
                && http.getCarrier().getRequestURI().startsWith("/api/live"));
    }

    @Bean
    public OpenAPI openApi() {
        String scheme = "bearerAuth";
        return new OpenAPI()
                .info(new Info().title("SecurePay API").version("0.1.0")
                        .description("Simulated digital banking with hybrid fraud detection. Virtual money only."))
                .addSecurityItem(new SecurityRequirement().addList(scheme))
                .components(new Components().addSecuritySchemes(scheme,
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
}
