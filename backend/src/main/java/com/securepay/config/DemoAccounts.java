package com.securepay.config;

import com.securepay.exception.ApiException;
import com.securepay.model.User;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;

/**
 * On a public demo the seeded logins are printed on the page and shared by every visitor. One visitor must not
 * be able to lock everyone else out, so for those accounts (and only while securepay.demo.public-demo is on):
 * password, PIN, two-step and "sign out everywhere" changes are refused, and failed sign-ins do not lock them.
 * Visitors who want to try those features register their own account.
 */
@Component
public class DemoAccounts {

    private final boolean publicDemo;
    private final Set<String> shared;

    public DemoAccounts(SecurePayProperties props) {
        this.publicDemo = props.demo().publicDemo();
        var seed = props.seed();
        this.shared = Set.of(seed.adminEmail().toLowerCase(Locale.ROOT), seed.demoEmail().toLowerCase(Locale.ROOT),
                DataSeeder.ANALYST_EMAIL);
    }

    public boolean isShared(User user) {
        return publicDemo && user.getEmail() != null && shared.contains(user.getEmail().toLowerCase(Locale.ROOT));
    }

    /**
     * The address to store for a sign-in. Everyone using a public demo can open the shared logins, including the
     * admin one, so no visitor's IP address is kept there for the others to read.
     */
    public String visibleIp(String ip) {
        return publicDemo ? "hidden" : ip;
    }

    /** Throws 403 when the user is a shared demo login on a public demo. */
    public void guard(User user, String what) {
        if (isShared(user)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You can't " + what + " on the shared demo login, because other "
                    + "visitors use it too. Register your own account to try this.");
        }
    }
}
