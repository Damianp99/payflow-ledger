package com.damianp.payflow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.damianp.payflow.exception.InvalidTransferException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MoneyPolicyTest {

    @Test
    void normalizesValidPositiveAmountToFourDecimals() {
        BigDecimal normalized = MoneyPolicy.normalizePositiveAmount(new BigDecimal("42.5"));
        assertThat(normalized).isEqualByComparingTo("42.5000");
        assertThat(normalized.scale()).isEqualTo(4);
    }

    @Test
    void rejectsZeroAndNegativeAmounts() {
        assertThatThrownBy(() -> MoneyPolicy.normalizePositiveAmount(BigDecimal.ZERO))
                .isInstanceOf(InvalidTransferException.class);
        assertThatThrownBy(() -> MoneyPolicy.normalizePositiveAmount(new BigDecimal("-10.00")))
                .isInstanceOf(InvalidTransferException.class);
    }

    @Test
    void rejectsMoreThanTwoDecimalPlaces() {
        assertThatThrownBy(() -> MoneyPolicy.normalizePositiveAmount(new BigDecimal("10.125")))
                .isInstanceOf(InvalidTransferException.class)
                .hasMessageContaining("at most 2 decimal places");
    }

    @Test
    void rejectsCrossCurrencyAccounts() {
        Account eur = new Account(UUID.randomUUID(), "Alice", "EUR", BigDecimal.TEN, Instant.now());
        Account usd = new Account(UUID.randomUUID(), "Bob", "USD", BigDecimal.TEN, Instant.now());

        assertThatThrownBy(() -> MoneyPolicy.ensureSameCurrency(eur, usd))
                .isInstanceOf(InvalidTransferException.class)
                .hasMessageContaining("Cross-currency");
    }
}
