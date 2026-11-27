package io.github.mrehder.reglet;


/** Invalid input or model values. */
public final class DocumentValidationException extends IllegalArgumentException implements RegletError {
    private static final long serialVersionUID = 1L;

    /** Creates the exception with a message. */
    public DocumentValidationException(String message) {
        super(message);
    }

    /** Creates the exception with a message and a parameter name, formatted like .NET {@code ArgumentException}. */
    public DocumentValidationException(String message, String paramName) {
        super(paramName == null ? message : message + " (Parameter '" + paramName + "')");
    }

    /** Creates the exception with a message and a cause. */
    public DocumentValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
