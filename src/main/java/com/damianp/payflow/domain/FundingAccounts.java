package com.damianp.payflow.domain;

import java.util.UUID;

public final class FundingAccounts {

    /** Seeded by V3__double_entry_funding.sql. Debited on every top-up. */
    public static final UUID EXTERNAL_FUNDING_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private FundingAccounts() {
    }
}
