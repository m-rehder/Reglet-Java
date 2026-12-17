package com.maganati.reglet.internal;

import com.maganati.reglet.ReadWarning;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * The warnings of one read. {@link #addOnce} keeps the messages in a set beside the list: searching the list for each of
 * many different warnings would be quadratic. Internal API.
 */
public final class WarningList extends ArrayList<ReadWarning> {
    private static final long serialVersionUID = 1;

    private final transient Set<String> messages = new HashSet<>();

    /** Adds a warning unless {@link #addOnce} has added the same message. */
    public void addOnce(String message) {
        if (messages.add(message)) {
            add(new ReadWarning(message));
        }
    }
}
