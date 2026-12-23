package com.securepay.service;

import com.securepay.config.DatabaseUrlConfigAccess;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TotpAndMailUnitTest {

    /** RFC 6238 appendix B test vectors (SHA-1 secret "12345678901234567890"), last 6 of the 8 published digits. */
    @Test
    void totpMatchesTheRfc6238TestVectors() {
        byte[] secret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        assertThat(TotpService.code(secret, 59 / 30)).isEqualTo("287082");            // 94287082
        assertThat(TotpService.code(secret, 1111111109L / 30)).isEqualTo("081804");    // 07081804
        assertThat(TotpService.code(secret, 1234567890L / 30)).isEqualTo("005924");    // 89005924
        assertThat(TotpService.code(secret, 20000000000L / 30)).isEqualTo("353130");   // 65353130
    }

    @Test
    void base32RoundTripsAndMatchesTheRfc4648Example() {
        assertThat(TotpService.base32("foobar".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YTBOI");
        byte[] random = new byte[20];
        new java.util.Random(7).nextBytes(random);
        assertThat(TotpService.decodeBase32(TotpService.base32(random))).isEqualTo(random);
    }

    @Test
    void reservedTestDomainsNeverReceiveMail() {
        assertThat(MailService.deliverable("demo@securepay.local")).isFalse();
        assertThat(MailService.deliverable("someone@example")).isFalse();
        assertThat(MailService.deliverable("a@b.test")).isFalse();
        assertThat(MailService.deliverable("a@foo.invalid")).isFalse();
        assertThat(MailService.deliverable("not-an-email")).isFalse();
        assertThat(MailService.deliverable("person@gmail.com")).isTrue();
        assertThat(MailService.deliverable("person@localmail.com")).isTrue();
    }

    @Test
    void hostingDatabaseUrlsBecomeJdbcSettings() {
        Map<String, Object> p = DatabaseUrlConfigAccess.parse("postgres://sp_user:p%40ss@dpg-abc-a.singapore-postgres.render.com/securepay");
        assertThat(p).containsEntry("spring.datasource.url", "jdbc:postgresql://dpg-abc-a.singapore-postgres.render.com:5432/securepay")
                .containsEntry("spring.datasource.username", "sp_user")
                .containsEntry("spring.datasource.password", "p@ss");
        assertThat(DatabaseUrlConfigAccess.parse("postgresql://u:pw@host:6543/db?sslmode=require"))
                .containsEntry("spring.datasource.url", "jdbc:postgresql://host:6543/db?sslmode=require");
        // Neon's form. pgjdbc spells the option channelBinding and ignores names it does not know, so it must be renamed.
        assertThat(DatabaseUrlConfigAccess.parse("postgresql://u:a+b@ep-x.aws.neon.tech/db?sslmode=require&channel_binding=require"))
                .containsEntry("spring.datasource.url", "jdbc:postgresql://ep-x.aws.neon.tech:5432/db?sslmode=require&channelBinding=require")
                .containsEntry("spring.datasource.password", "a+b"); // a plus sign is a plus sign, not a space
        assertThat(org.postgresql.PGProperty.forName("channelBinding")).isNotNull();
        assertThat(DatabaseUrlConfigAccess.parse("mysql://u:p@h/db")).isEmpty();
    }
}
