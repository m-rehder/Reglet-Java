package io.github.mrehder.reglet.internal.xml;

/** Malformed or forbidden XML (C# {@code XmlException}). Internal API. */
public final class XmlException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int lineNumber;
    private final int linePosition;

    /** Creates the exception with position. */
    public XmlException(String message, int lineNumber, int linePosition) {
        super(lineNumber > 0 ? message + " Line " + lineNumber + ", position " + linePosition + "." : message);
        this.lineNumber = lineNumber;
        this.linePosition = linePosition;
    }

    /** The line (1-based) or 0. */
    public int lineNumber() {
        return lineNumber;
    }

    /** The column (1-based) or 0. */
    public int linePosition() {
        return linePosition;
    }
}
