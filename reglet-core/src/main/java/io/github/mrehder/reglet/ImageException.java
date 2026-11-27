package io.github.mrehder.reglet;


/** Image data is corrupted, incomplete or unsupported. */
public final class ImageException extends RuntimeException implements RegletError {
    private static final long serialVersionUID = 1L;

    /** Creates the exception with a message. */
    public ImageException(String message) {
        super(message);
    }

    /** Creates the exception with a message and a cause. */
    public ImageException(String message, Throwable cause) {
        super(message, cause);
    }
}
