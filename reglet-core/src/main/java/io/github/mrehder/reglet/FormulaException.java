package io.github.mrehder.reglet;


/** A worksheet formula cannot be calculated (see {@link WorksheetCell#evaluate}). */
public final class FormulaException extends IllegalStateException implements RegletError {
    private static final long serialVersionUID = 1L;

    /** Creates the exception with a message. */
    public FormulaException(String message) {
        super(message);
    }

    /** Creates the exception with a message and a cause. */
    public FormulaException(String message, Throwable cause) {
        super(message, cause);
    }
}
