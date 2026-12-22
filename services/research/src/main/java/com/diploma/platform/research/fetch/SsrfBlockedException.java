package com.diploma.platform.research.fetch;

/**
 * Raised when a fetch target fails the SSRF guard.
 */
public class SsrfBlockedException extends RuntimeException {

    public SsrfBlockedException(String message) {
        super(message);
    }
}
