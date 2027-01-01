package com.offpay.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.offpay.allowance.LockOfflineAllowanceRequest;
import com.offpay.allowance.OfflineAllowanceResponse;
import com.offpay.domain.entity.LedgerPosting;
import com.offpay.domain.enums.AllowanceStatus;
import com.offpay.domain.enums.EntrySide;
import com.offpay.domain.enums.TxType;
import com.offpay.exception.DeviceRegistrationException;
import com.offpay.exception.InsufficientFundsException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OfflineAllowanceServiceTest {

    private final SettlementTestWorld world = new SettlementTestWorld();

    @Test
    void lockMovesFundsIntoAllowanceAndPostsABalancedOfflineLockJournal() {
        OfflineAllowanceResponse response = world.lockAllowance("100", 60);

        assertThat(world.sender.getAvailableBalance()).isEqualByComparingTo("900");
        assertThat(world.sender.getOfflineLockedCap()).isEqualByComparingTo("100");
        assertThat(world.escrow().getAvailableBalance()).isEqualByComparingTo("100");

        assertThat(response.status()).isEqualTo(AllowanceStatus.ACTIVE);
        assertThat(response.allocatedAmount()).isEqualByComparingTo("100");
        assertThat(response.remainingAmount()).isEqualByComparingTo(response.allocatedAmount());
        assertThat(response.expiresAt()).isEqualTo(world.clock.instant().plus(Duration.ofMinutes(60)));

        assertThat(world.journalsOfType(TxType.OFFLINE_LOCK)).hasSize(1);
        assertThat(world.postings).hasSize(2);
        LedgerPosting debit = world.postings.stream().filter(p -> p.getEntrySide() == EntrySide.DEBIT)
                .findFirst().orElseThrow();
        LedgerPosting credit = world.postings.stream().filter(p -> p.getEntrySide() == EntrySide.CREDIT)
                .findFirst().orElseThrow();
        assertThat(debit.getAccount()).isSameAs(world.sender);
        assertThat(debit.getSignedDelta()).isEqualByComparingTo("-100");
        assertThat(debit.getBalanceAfter()).isEqualByComparingTo("900");
        assertThat(credit.getAccount()).isSameAs(world.escrow());
        assertThat(credit.getSignedDelta()).isEqualByComparingTo("100");
        assertThat(world.netSignedDelta()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void lockBeyondAvailableBalanceIsRejectedWithoutSideEffects() {
        assertThatThrownBy(() -> world.lockAllowance("1000.0001", 60))
                .isInstanceOf(InsufficientFundsException.class);

        assertThat(world.sender.getAvailableBalance()).isEqualByComparingTo("1000");
        assertThat(world.allowances).isEmpty();
        assertThat(world.postings).isEmpty();
    }

    @Test
    void deviceOfAnotherAccountCannotLockAllowance() {
        try {
            assertThatThrownBy(() -> world.allowanceService.lockAllowance(new LockOfflineAllowanceRequest(
                    world.receiver.getId(), world.deviceId, new BigDecimal("10"), 30)))
                    .isInstanceOf(DeviceRegistrationException.class);
        } finally {
            world.endTransaction();
        }
        assertThat(world.allowances).isEmpty();
    }

    @Test
    void ttlOutsideConfiguredBoundsAndBadAmountsAreRejected() {
        assertThatThrownBy(() -> world.lockAllowance("10", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> world.lockAllowance("10", 10_081)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> world.lockAllowance("0", 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> world.allowanceService.lockAllowance(new LockOfflineAllowanceRequest(
                world.sender.getId(), UUID.randomUUID(), BigDecimal.TEN, 10)))
                .isInstanceOf(com.offpay.exception.ResourceNotFoundException.class);
        world.endTransaction();
    }
}
