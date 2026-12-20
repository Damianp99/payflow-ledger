package com.damianp.payflow.exception;

public class ConcurrentTransferException extends RuntimeException {

    public ConcurrentTransferException(String message, Throwable cause) {
        super(message, cause);
    }
}
