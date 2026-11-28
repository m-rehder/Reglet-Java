package com.maganati.reglet.mcp;

/** An error the agent can read: it becomes a tool result with {@code isError}, not a protocol error. */
public final class McpException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public McpException(String message) {
        super(message);
    }

    public McpException(String message, Throwable cause) {
        super(message, cause);
    }
}
