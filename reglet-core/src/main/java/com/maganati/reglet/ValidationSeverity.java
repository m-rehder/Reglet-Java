package com.maganati.reglet;

/** How serious a validation finding is. */
public enum ValidationSeverity {
    /** The file opens, but something may be lost or need a newer program (for example Office 2010 or later). */
    WARNING,

    /** A program may refuse the file or offer to repair it. */
    ERROR;

    /** The name as .NET writes the enum: {@code Warning}, {@code Error}. */
    @Override
    public String toString() {
        return this == WARNING ? "Warning" : "Error";
    }
}
