package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DocumentValidationException;
import java.util.Objects;

/**
 * Validates internal package paths (ZIP entry names). Absolute paths, drive specifiers, backslashes and
 * parent traversal ({@code ..}) are rejected so that a package cannot escape the target tree. Internal API.
 */
public final class PackagePath {
    private PackagePath() {}

    public static String validate(String partName) {
        if (Objects.requireNonNull(partName, "partName").isEmpty()) {
            throw new IllegalArgumentException("partName must not be empty.");
        }
        if (partName.charAt(0) == '/' || partName.charAt(0) == '\\' || partName.contains(":")) {
            throw new DocumentValidationException("The package path '" + partName + "' must not be absolute.", "partName");
        }
        // Backslashes are read as separators when unzipping under Windows and would bypass the segment check.
        if (partName.contains("\\")) {
            throw new DocumentValidationException("The package path '" + partName + "' must not contain backslashes.", "partName");
        }
        for (String segment : partName.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new DocumentValidationException("The package path '" + partName + "' contains invalid segments.", "partName");
            }
        }
        return partName;
    }
}
