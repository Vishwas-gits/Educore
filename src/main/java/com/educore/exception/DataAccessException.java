package com.educore.exception;

public class DataAccessException extends RuntimeException {

    private final int vendorErrorCode;

    public DataAccessException(String message, Throwable cause) {
        this(message, 0, cause);
    }

    public DataAccessException(String message, int vendorErrorCode, Throwable cause) {
        super(message, cause);
        this.vendorErrorCode = vendorErrorCode;
    }

    public int getVendorErrorCode() {
        return vendorErrorCode;
    }
}
