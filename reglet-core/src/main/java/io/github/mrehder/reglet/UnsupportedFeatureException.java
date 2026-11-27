package io.github.mrehder.reglet;


/** A feature cannot be rendered in the target format (or in version 1). */
public final class UnsupportedFeatureException extends UnsupportedOperationException implements RegletError {
    private static final long serialVersionUID = 1L;

    /** Creates the exception with a message. */
    public UnsupportedFeatureException(String message) {
        super(message);
    }

    /** Creates the exception with a message and a cause. */
    public UnsupportedFeatureException(String message, Throwable cause) {
        super(message, cause);
    }
}
