package com.securepay.ledger;

import java.math.BigDecimal;

/**
 * Rupees at the edges, whole paise inside. The database and the ledger only ever hold integers (BIGINT paise);
 * the API reads and writes exact decimal rupees. Nothing here rounds: a fraction of a paisa is an error.
 */
public final class Money {

    private Money() {
    }

    /** 12.34 rupees to 1234 paise. Throws ArithmeticException for more than two decimals or an overflow. */
    public static long toPaise(BigDecimal rupees) {
        return rupees.movePointRight(2).longValueExact();
    }

    public static Long toPaiseOrNull(BigDecimal rupees) {
        return rupees == null ? null : toPaise(rupees);
    }

    /** 1234 paise to 12.34 rupees, always with two decimals. */
    public static BigDecimal toRupees(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }

    public static BigDecimal toRupeesOrNull(Long paise) {
        return paise == null ? null : toRupees(paise);
    }
}
