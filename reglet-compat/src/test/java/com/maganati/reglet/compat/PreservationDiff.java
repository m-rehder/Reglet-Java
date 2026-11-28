package com.maganati.reglet.compat;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * PreservationDiff (AF02): compares the package parts of an original and a rewritten document. For ZIP packages it
 * reports per part whether it survived unchanged, changed, was added or was lost; anything else is compared as a whole.
 */
final class PreservationDiff {
    private PreservationDiff() {}

    enum Status { UNCHANGED, CHANGED, ADDED, REMOVED }

    record Part(String name, Status status) {
        @Override
        public String toString() {
            return status + ": " + name;
        }
    }

    /** Classifies every part of the original against the rewritten document. */
    static List<Part> compare(byte[] original, byte[] rewritten) {
        if (!isZip(original) || !isZip(rewritten)) {
            return List.of(new Part("<document>", Arrays.equals(original, rewritten) ? Status.UNCHANGED : Status.CHANGED));
        }
        Map<String, String> before = hashes(original);
        Map<String, String> after = hashes(rewritten);
        TreeSet<String> names = new TreeSet<>(before.keySet());
        names.addAll(after.keySet());
        List<Part> result = new ArrayList<>();
        for (String name : names) {
            Status status = !before.containsKey(name) ? Status.ADDED : !after.containsKey(name) ? Status.REMOVED
                    : before.get(name).equals(after.get(name)) ? Status.UNCHANGED : Status.CHANGED;
            result.add(new Part(name, status));
        }
        return result;
    }

    /** The lost parts (present in the original, absent after the rewrite). */
    static List<Part> losses(List<Part> differences) {
        return differences.stream().filter(difference -> difference.status() == Status.REMOVED).toList();
    }

    /** The status of one named part. */
    static Status status(byte[] original, byte[] rewritten, String name) {
        return compare(original, rewritten).stream().filter(part -> part.name().equals(name)).findFirst().orElseThrow().status();
    }

    private static Map<String, String> hashes(byte[] zip) {
        Map<String, String> parts = new TreeMap<>();
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (Packages.Entry entry : Packages.entries(zip)) {
                parts.put(entry.name(), HexFormat.of().formatHex(sha.digest(entry.data())));
            }
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
        return parts;
    }

    private static boolean isZip(byte[] data) {
        return data.length >= 4 && data[0] == 0x50 && data[1] == 0x4B && data[2] == 0x03 && data[3] == 0x04;
    }
}
