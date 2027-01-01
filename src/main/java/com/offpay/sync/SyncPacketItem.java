package com.offpay.sync;

import com.offpay.crypto.EncryptedPaymentEnvelope;

public record SyncPacketItem(EncryptedPaymentEnvelope envelope, long localSeqNo,
                             String prevTxHash, String txHash) { }
