package com.securepay;

import com.securepay.config.SharedRedis;
import com.securepay.dto.AuthDtos.AuthResponse;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.model.Alert;
import com.securepay.repository.UserRepository;
import com.securepay.security.RateLimiter;
import com.securepay.service.AlertService;
import com.securepay.service.AuthService;
import com.securepay.service.DemoResetService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Two complete servers, started at the same moment on one empty PostgreSQL and one Redis, behave like one:
 * shared rate limits, live updates that reach browsers connected to the other server, and demo data created once.
 * And when Redis hangs, each server carries on alone. Skipped without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisTwoInstancesTest {

    private static final ClientInfo CLIENT = new ClientInfo("127.0.0.1", "JUnit", "device-registered");
    private static final long MINUTE = 60_000;

    @Container
    // Docker Desktop on Windows sometimes swallows the first connections to a new container. Give up on such an attempt
    // after 5 s, so the pool tries again instead of waiting for it until start-up fails.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine").withUrlParam("loginTimeout", "5");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7").withExposedPorts(6379);

    static ConfigurableApplicationContext a;
    static ConfigurableApplicationContext b;

    @BeforeAll
    static void startBothAtOnce() {
        var first = CompletableFuture.supplyAsync(RedisTwoInstancesTest::server);
        var second = CompletableFuture.supplyAsync(RedisTwoInstancesTest::server);
        a = first.join();
        b = second.join();
        // The two connections to Redis (counters, live updates) are made in the background; wait for both, on both servers.
        for (var pair : List.of(List.of(a, b), List.of(b, a))) {
            AtomicBoolean heard = new AtomicBoolean();
            pair.get(1).getBean(SharedRedis.class).subscribe(m -> { if (m.equals("warm-up")) heard.set(true); }, () -> { });
            await().atMost(Duration.ofSeconds(40)).until(() -> {
                pair.get(0).getBean(SharedRedis.class).publish("warm-up");
                return heard.get();
            });
        }
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            String key = "warm-up:" + UUID.randomUUID();
            limiter(a).allow(key, 1, MINUTE);
            return !limiter(b).allow(key, 1, MINUTE);
        });
    }

    @AfterAll
    static void stop() {
        if (a != null) a.close();
        if (b != null) b.close();
    }

    // Real servers are separate processes, but these two share one JVM and so one Logback, which cannot be set up by two
    // threads at once. They take turns for that, then wait for each other, so the database work starts together.
    private static final Semaphore LOGGING = new Semaphore(1);
    private static final CyclicBarrier TOGETHER = new CyclicBarrier(2);

    private static void startTogether(ConfigurableApplicationContext context) {
        LOGGING.release();
        try {
            TOGETHER.await(60, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("the other server did not get this far", e);
        }
    }

    private static ConfigurableApplicationContext server() {
        LOGGING.acquireUninterruptibly();
        return new SpringApplicationBuilder(SecurePayApplication.class, TestClockConfig.class)
                .initializers(RedisTwoInstancesTest::startTogether)
                .web(WebApplicationType.SERVLET).run(
                        "--server.port=0", "--spring.profiles.active=postgres", "--securepay.scheduler.enabled=false",
                        "--securepay.jwt.secret=test-only-0123456789abcdef0123456789abcdef",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--spring.datasource.hikari.maximum-pool-size=5", "--spring.jmx.enabled=false",
                        "--securepay.redis-url=redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    }

    private static RateLimiter limiter(ConfigurableApplicationContext server) {
        return server.getBean(RateLimiter.class);
    }

    @Test
    void demoDataIsCreatedOnce() {
        JdbcTemplate jdbc = a.getBean(JdbcTemplate.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = 'demo@securepay.local'", Long.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE system_account", Long.class)).isOne();
    }

    @Test
    void aLimitCountsRequestsToBothServers() {
        String key = "test:" + UUID.randomUUID();
        assertThat(limiter(a).allow(key, 3, MINUTE)).isTrue();
        assertThat(limiter(b).allow(key, 3, MINUTE)).isTrue();
        assertThat(limiter(a).allow(key, 3, MINUTE)).isTrue();
        assertThat(limiter(b).allow(key, 3, MINUTE)).isFalse();
        assertThat(limiter(a).allow(key, 3, MINUTE)).isFalse();
        assertThat(limiter(a).allow("other:" + key, 3, MINUTE)).isTrue();
    }

    @Test
    void anAlertRaisedOnOneServerReachesTheBrowserOnTheOther() {
        AuthResponse asha = register("Asha");
        List<String> stream = listen(b, asha.token());
        await().atMost(Duration.ofSeconds(10)).until(() -> stream.toString().contains("event:ready"));

        a.getBean(AlertService.class).notify(a.getBean(UserRepository.class).findById(asha.user().id()).orElseThrow(),
                "TEST", Alert.Severity.INFO, "Hello from the other server", null);

        await().atMost(Duration.ofSeconds(10)).until(() -> stream.toString().contains("Hello from the other server"));
    }

    @Test
    void signingOutEverywhereOnOneServerEndsTheStreamOnTheOther() {
        AuthResponse ravi = register("Ravi");
        List<String> stream = listen(b, ravi.token());
        await().atMost(Duration.ofSeconds(10)).until(() -> stream.toString().contains("event:ready"));

        a.getBean(AuthService.class).logoutEverywhere(ravi.user().id());

        // Well before the 20-second heartbeat would have noticed.
        await().atMost(Duration.ofSeconds(8)).until(() -> stream.contains("END"));
    }

    @Test
    void theDemoResetClearsTheSharedCounters() {
        String key = "reset:" + UUID.randomUUID();
        limiter(a).allow(key, 1, MINUTE);
        assertThat(limiter(b).allow(key, 1, MINUTE)).isFalse();
        a.getBean(DemoResetService.class).reset();
        assertThat(limiter(b).allow(key, 1, MINUTE)).isTrue();
    }

    @Test
    void whenRedisHangsEachServerKeepsLimitingOnItsOwn() {
        var docker = REDIS.getDockerClient();
        docker.pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            String key = "down:" + UUID.randomUUID();
            long started = System.nanoTime();
            assertThat(limiter(a).allow(key, 2, MINUTE)).isTrue();
            assertThat(limiter(a).allow(key, 2, MINUTE)).isTrue();
            assertThat(limiter(a).allow(key, 2, MINUTE)).isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        } finally {
            docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).until(() -> {
            String key = "back:" + UUID.randomUUID();
            limiter(a).allow(key, 1, MINUTE);
            return !limiter(b).allow(key, 1, MINUTE);
        });
    }

    private static AuthResponse register(String name) {
        return a.getBean(AuthService.class).register(new RegisterRequest(name,
                name.toLowerCase() + "-" + UUID.randomUUID() + "@test.local", "Test@12345"), CLIENT);
    }

    /** Lines received so far; "END" once the server closed the stream. */
    private static List<String> listen(ConfigurableApplicationContext server, String token) {
        List<String> lines = new CopyOnWriteArrayList<>();
        URI uri = URI.create("http://localhost:" + server.getEnvironment().getProperty("local.server.port") + "/api/live");
        Thread.ofVirtual().start(() -> {
            try (HttpClient http = HttpClient.newHttpClient();
                 var in = new BufferedReader(new InputStreamReader(http.send(HttpRequest.newBuilder(uri)
                         .header("Authorization", "Bearer " + token).build(), HttpResponse.BodyHandlers.ofInputStream()).body()))) {
                for (String line; (line = in.readLine()) != null; ) lines.add(line);
            } catch (Exception e) {
                // counts as closed
            }
            lines.add("END");
        });
        return lines;
    }
}
