package io.github.mrehder.reglet;


/** A font file is corrupted or unsupported. */
public final class FontException extends RuntimeException implements RegletError {
    private static final long serialVersionUID = 1L;

    /** Creates the exception with a message. */
    public FontException(String message) {
        super(message);
    }

    /** Creates the exception with a message and a cause. */
    public FontException(String message, Throwable cause) {
        super(message, cause);
    }
}
