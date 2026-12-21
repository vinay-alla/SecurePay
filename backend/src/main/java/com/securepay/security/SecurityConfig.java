package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtAuthFilter jwtFilter,
                                           RateLimitFilter rateLimitFilter, PaymentRateLimitFilter paymentLimit,
                                           SecurityHeaders securityHeaders, SecurePayProperties props) throws Exception {
        http
                // API calls carry the access token in the Authorization header, which a forged cross-site request
                // cannot add. The only cookie is the refresh token: SameSite=Strict, limited to /api/auth, and the two
                // endpoints that read it also demand a custom header and a known Origin (AuthController.checkOrigin).
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> {
                })
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h.frameOptions(f -> f.sameOrigin()) // lets the dev H2 console render
                        .addHeaderWriter(securityHeaders))
                .authorizeHttpRequests(auth -> auth
                        // The end of a live stream: the request itself was already authorised when it started.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.POST, RateLimitFilter.PUBLIC_AUTH_PATHS.toArray(String[]::new)).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/refresh", "/api/auth/logout", "/api/webhooks/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/support/faq", "/api/public/**").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs/**", "/h2-console/**", "/error").permitAll()
                        // Prometheus scrape: open on a private network, bearer token when METRICS_TOKEN is set.
                        .requestMatchers("/actuator/prometheus").access((authentication, ctx) ->
                                new org.springframework.security.authorization.AuthorizationDecision(
                                        metricsAllowed(props.metricsToken(), ctx.getRequest().getHeader("Authorization"))))
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/**", "/actuator/**").authenticated()
                        // Everything else is the single-page frontend (served from the same origin in the Docker image).
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> {
                            res.setStatus(401);
                            res.setContentType("application/json");
                            res.getWriter().write("{\"status\":401,\"error\":\"Unauthorized\",\"message\":\"Please sign in again.\"}");
                        })
                        .accessDeniedHandler((req, res, ex) -> {
                            res.setStatus(403);
                            res.setContentType("application/json");
                            res.getWriter().write("{\"status\":403,\"error\":\"Forbidden\",\"message\":\"You do not have permission to do that.\"}");
                        }))
                .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(paymentLimit, JwtAuthFilter.class);
        return http.build();
    }

    static boolean metricsAllowed(String token, String authorization) {
        if (token == null || token.isBlank()) return true;
        if (authorization == null) return false;
        return java.security.MessageDigest.isEqual(("Bearer " + token).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                authorization.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(SecurePayProperties props) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(props.corsOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Device-Id", "X-Payment-Pin",
                "X-SecurePay-Client"));
        config.setExposedHeaders(List.of("Content-Disposition"));
        config.setAllowCredentials(true); // the refresh cookie, for a frontend served from another origin in development
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /** Stop Spring Boot from also registering our filters on the plain servlet chain (they run inside Security's chain). */
    @Bean
    public FilterRegistrationBean<JwtAuthFilter> jwtFilterRegistration(JwtAuthFilter filter) {
        FilterRegistrationBean<JwtAuthFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setEnabled(false);
        return reg;
    }

    @Bean
    public FilterRegistrationBean<PaymentRateLimitFilter> paymentLimitRegistration(PaymentRateLimitFilter filter) {
        FilterRegistrationBean<PaymentRateLimitFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setEnabled(false);
        return reg;
    }

    @Bean
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setEnabled(false);
        return reg;
    }
}
