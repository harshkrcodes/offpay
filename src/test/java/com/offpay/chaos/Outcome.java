package com.offpay.chaos;

import java.util.Locale;

enum Outcome {
    SETTLED, DUPLICATE, INSUFFICIENT, STALE_NONCE, EXPIRED, REJECTED, ERROR;

    /** Maps your status names or exception class names. Unknown values are ERROR so they fail loudly. */
    static Outcome from(String raw) {
        String s = raw.toUpperCase(Locale.ROOT).replace("_", "");
        if (s.equals("SETTLED") || s.equals("SUCCESS")) return SETTLED;
        if (s.contains("DATAINTEGRITY")) return ERROR;   // a leaked constraint violation is a bug
        if (s.contains("DUPLICATE") || s.contains("ALREADY")) return DUPLICATE;
        if (s.contains("INSUFFICIENT") || s.contains("ALLOWANCE")) return INSUFFICIENT;
        if (s.contains("NONCE") || s.contains("REPLAY")) return STALE_NONCE;
        if (s.contains("EXPIRED") || s.contains("TTL")) return EXPIRED;
        if (s.contains("REJECT") || s.contains("QUARANTINE")) return REJECTED;
        return ERROR;
    }
}