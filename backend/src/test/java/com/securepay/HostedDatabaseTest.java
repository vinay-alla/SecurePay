package com.securepay;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the app the way a hosted PostgreSQL such as Neon is used (docs/DATABASE_MOVE.md): only DATABASE_URL is set, TLS and
 * channel binding are required, the login is an ordinary role rather than a superuser, and the password has symbols in
 * it. Every migration must run and the demo data must be seeded. Skipped without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class HostedDatabaseTest {

    /** The Debian image: unlike the Alpine one it ships a self-signed certificate, so TLS can be switched on. */
    @Container
    static final PostgreSQLContainer<?> SERVER = new PostgreSQLContainer<>(DockerImageName.parse("postgres:18"))
            .withCommand("postgres", "-c", "ssl=on", "-c", "ssl_cert_file=/etc/ssl/certs/ssl-cert-snakeoil.pem",
                    "-c", "ssl_key_file=/etc/ssl/private/ssl-cert-snakeoil.key");

    @Test
    void startsFromOneDatabaseUrlOverTlsWithoutASuperuser() throws Exception {
        psql("CREATE ROLE sp_owner LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD 'a+b/c@d'");
        psql("CREATE DATABASE hosted OWNER sp_owner");
        String url = "postgresql://sp_owner:a+b%2Fc%40d@" + SERVER.getHost() + ":" + SERVER.getMappedPort(5432)
                + "/hosted?sslmode=require&channel_binding=require&sslResponseTimeout=30000"; // the last one: a busy test machine
        try (ConfigurableApplicationContext app = new SpringApplicationBuilder(SecurePayApplication.class)
                .run("--DATABASE_URL=" + url, "--spring.profiles.active=postgres", "--server.port=0",
                        "--securepay.scheduler.enabled=false", "--securepay.ml.enabled=false",
                        "--securepay.jwt.secret=test-only-0123456789abcdef0123456789abcdef")) {
            JdbcTemplate jdbc = app.getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForObject("SELECT current_user::text", String.class)).isEqualTo("sp_owner");
            assertThat(jdbc.queryForObject("SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()", Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE NOT success", Long.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history", Long.class)).isGreaterThanOrEqualTo(10);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = 'demo@securepay.local'", Long.class)).isOne();
        }
    }

    private static void psql(String sql) throws Exception {
        var result = SERVER.execInContainer("psql", "-U", SERVER.getUsername(), "-d", SERVER.getDatabaseName(), "-c", sql);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }
}
