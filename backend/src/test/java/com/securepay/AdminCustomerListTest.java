package com.securepay;

import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.service.AdminService;
import com.securepay.service.AuthService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The admin customer list costs the same few queries whatever the page size. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.datasource.url=jdbc:h2:mem:admin-list;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@Import(TestClockConfig.class)
class AdminCustomerListTest {

    @Autowired AdminService admin;
    @Autowired AuthService auth;
    @Autowired EntityManagerFactory emf;

    @Test
    void thePageSizeDoesNotChangeTheNumberOfQueries() {
        for (int i = 0; i < 12; i++) {
            auth.register(new RegisterRequest("Customer " + i, "list-" + UUID.randomUUID() + "@test.local", "Test@12345"),
                    new ClientInfo("127.0.0.1", "JUnit", "d"));
        }
        long small = queriesFor(2);
        long large = queriesFor(25);
        assertThat(large).isEqualTo(small).isLessThanOrEqualTo(3); // the page, its total and the accounts
    }

    @Test
    void everyCustomerKeepsTheirOwnAccountsInOrder() {
        var page = admin.customers(0, 100);
        var demo = page.items().stream().filter(c -> c.email().equals("demo@securepay.local")).findFirst().orElseThrow();
        assertThat(demo.accounts()).extracting("type").containsExactly("SAVINGS", "CURRENT");
        assertThat(demo.accounts()).allMatch(a -> a.ownerName().equals("Demo Customer"));
        assertThat(page.items().stream().filter(c -> c.email().equals("admin@securepay.local")).findFirst().orElseThrow().accounts()).isEmpty();
    }

    private long queriesFor(int size) {
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        assertThat(admin.customers(0, size).items()).hasSize(size);
        return stats.getPrepareStatementCount();
    }
}
