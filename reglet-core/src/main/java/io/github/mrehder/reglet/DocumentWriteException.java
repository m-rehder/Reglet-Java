package io.github.mrehder.reglet;

import java.io.IOException;

/** Error when writing to the target file or stream. */
public final class DocumentWriteException extends IOException implements RegletError {
    private static final long serialVersionUID = 1L;

    /** Creates the exception with a message. */
    public DocumentWriteException(String message) {
        super(message);
    }

    /** Creates the exception with a message and a cause. */
    public DocumentWriteException(String message, Throwable cause) {
        super(message, cause);
    }
}
