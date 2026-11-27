package com.maganati.reglet.odt;

import java.util.Objects;

/** Options for the ODT reader. */
public final class OdtReadOptions implements Cloneable {
    /** Default options. */
    public static final OdtReadOptions DEFAULT = new OdtReadOptions();

    private String password;

    /** Creates options with default values. */
    public OdtReadOptions() {}

    /** The password of an encrypted ODT (OF-E05). A document without encryption ignores it. */
    public String password() {
        return password;
    }

    /** Returns a copy with {@link #password()} set. */
    public OdtReadOptions withPassword(String value) {
        OdtReadOptions copy = copy();
        copy.password = value;
        return copy;
    }

    private OdtReadOptions copy() {
        try {
            return (OdtReadOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof OdtReadOptions other && Objects.equals(password, other.password);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(password);
    }
}
