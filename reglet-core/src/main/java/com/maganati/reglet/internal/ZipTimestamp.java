package com.maganati.reglet.internal;

import java.time.LocalDateTime;

/** The fixed modification time of every ZIP entry the writers create, so equal input gives equal bytes. */
public final class ZipTimestamp {
    /**
     * 1980-01-01 00:00:02, the first DOS time after 00:00:00: the JDK treats exactly 1980-01-01 00:00:00 as its
     * "before 1980" marker and then adds an extended-timestamp extra field to the entry, which ODF forbids for
     * {@code mimetype} (.NET writes 00:00:00 without an extra field).
     */
    public static final LocalDateTime FIXED = LocalDateTime.of(1980, 1, 1, 0, 0, 2);

    private ZipTimestamp() {}
}
