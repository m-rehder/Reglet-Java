package com.maganati.reglet.pdf;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntSupplier;

/** Assigns stable, consecutive PDF object numbers and prevents duplicate objects via a logical key (e.g. the same font on several pages). */
final class PdfObjectRegistry {
    private final Map<String, Integer> byKey = new HashMap<>();
    private int last;

    /** The last object number handed out. */
    int lastObjectNumber() {
        return last;
    }

    /** Reserves the next object number. */
    int reserve() {
        return ++last;
    }

    /** The object number for a key, or null. */
    Integer get(String key) {
        Objects.requireNonNull(key, "key");
        return byKey.get(key);
    }

    /** Returns the existing object number for the key or creates it via {@code create} and remembers it. */
    int getOrAdd(String key, IntSupplier create) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(create, "create");
        Integer existing = byKey.get(key);
        if (existing != null) {
            return existing;
        }
        int objectNumber = create.getAsInt();
        byKey.put(key, objectNumber);
        return objectNumber;
    }
}
