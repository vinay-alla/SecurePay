package com.securepay.config;

import java.util.Map;

/** Lets tests in other packages call the package-private parser. */
public final class DatabaseUrlConfigAccess {

    private DatabaseUrlConfigAccess() {
    }

    public static Map<String, Object> parse(String url) {
        return DatabaseUrlConfig.parse(url);
    }
}
