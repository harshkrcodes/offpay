package com.offpay.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.offpay.domain.enums.AccountStatus;
import com.offpay.exception.InsufficientFundsException;
import com.offpay.exception.InvalidAccountStateException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AccountTest {

    private Account account(String balance) {
        return Account.builder().handle("alice").currency("INR")
                .availableBalance(new BigDecimal(balance)).build();
    }

    @Test
    void debitAndCreditAdjustBalanceAtScaleFour() {
        Account a = account("100.0000");
        a.debit(new BigDecimal("30.25"));
        a.credit(new BigDecimal("5"));

        assertThat(a.getAvailableBalance()).isEqualByComparingTo("74.7500");
        assertThat(a.getAvailableBalance().scale()).isEqualTo(4);
    }

    @Test
    void debitBeyondBalanceIsRejected() {
        assertThatThrownBy(() -> account("10").debit(new BigDecimal("10.0001")))
                .isInstanceOf(InsufficientFundsException.class);
    }

    @Test
    void suspendedAccountCannotMoveMoney() {
        Account a = account("10");
        a.setStatus(AccountStatus.SUSPENDED);

        assertThatThrownBy(() -> a.credit(BigDecimal.ONE)).isInstanceOf(InvalidAccountStateException.class);
    }

    @Test
    void nonPositiveOrOverPreciseAmountsAreRejected() {
        Account a = account("10");

        assertThatThrownBy(() -> a.debit(BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> a.credit(new BigDecimal("0.00001"))).isInstanceOf(IllegalArgumentException.class);
    }
}
