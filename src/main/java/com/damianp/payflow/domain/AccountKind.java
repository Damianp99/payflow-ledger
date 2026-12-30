package com.damianp.payflow.domain;

public enum AccountKind {
    /** Account owned by a customer. Balance can never go below zero. */
    CUSTOMER,
    /** Internal system account that funds top-ups. May carry a negative balance. */
    FUNDING
}
