package com.damianp.payflow.domain;

import com.damianp.payflow.exception.InvalidTransferException;
import java.math.BigDecimal;
import java.math.RoundingMode;

public final class MoneyPolicy {

    private static final int MAX_INPUT_SCALE = 2;
    private static final int STORAGE_SCALE = 4;

    private MoneyPolicy() {
    }

    public static BigDecimal normalizePositiveAmount(BigDecimal rawAmount) {
        if (rawAmount == null || rawAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidTransferException("Amount must be strictly positive");
        }
        if (rawAmount.stripTrailingZeros().scale() > MAX_INPUT_SCALE) {
            throw new InvalidTransferException("Amount supports at most " + MAX_INPUT_SCALE + " decimal places");
        }
        return rawAmount.setScale(STORAGE_SCALE, RoundingMode.HALF_UP);
    }

    public static void ensureSameCurrency(Account source, Account target) {
        if (!source.getCurrency().equals(target.getCurrency())) {
            throw new InvalidTransferException("Cross-currency transfers are not supported");
        }
    }
}
