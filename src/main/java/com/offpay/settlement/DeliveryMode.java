package com.offpay.settlement;

/** How the envelope reached the server. Informational (logged / used for risk scoring later). */
public enum DeliveryMode {
    DIRECT,
    RELAY,
    BATCH_SYNC
}
