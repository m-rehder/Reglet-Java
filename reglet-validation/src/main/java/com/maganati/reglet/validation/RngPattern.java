package com.maganati.reglet.validation;

/**
 * A simplified RELAX NG pattern for James Clark's derivative algorithm ("An algorithm for RELAX NG validation", 2002).
 * Patterns are created through {@link RngPatterns}, which shares equal ones, so derivatives can be cached by identity.
 * (C# {@code Pattern}; renamed beside {@code java.util.regex.Pattern}.)
 */
abstract sealed class RngPattern {
    final int id;

    RngPattern(int id) {
        this.id = id;
    }

    abstract boolean nullable();

    static final class Empty extends RngPattern {
        Empty(int id) {
            super(id);
        }

        @Override
        boolean nullable() {
            return true;
        }
    }

    static final class NotAllowed extends RngPattern {
        NotAllowed(int id) {
            super(id);
        }

        @Override
        boolean nullable() {
            return false;
        }
    }

    static final class Text extends RngPattern {
        Text(int id) {
            super(id);
        }

        @Override
        boolean nullable() {
            return true;
        }
    }

    /** Two patterns; the nullability is fixed at creation. */
    abstract static sealed class Binary extends RngPattern {
        final RngPattern first;
        final RngPattern second;
        private final boolean nullable;

        Binary(int id, RngPattern first, RngPattern second, boolean nullable) {
            super(id);
            this.first = first;
            this.second = second;
            this.nullable = nullable;
        }

        @Override
        boolean nullable() {
            return nullable;
        }
    }

    static final class Choice extends Binary {
        Choice(int id, RngPattern first, RngPattern second) {
            super(id, first, second, first.nullable() || second.nullable());
        }
    }

    static final class Interleave extends Binary {
        Interleave(int id, RngPattern first, RngPattern second) {
            super(id, first, second, first.nullable() && second.nullable());
        }
    }

    static final class Group extends Binary {
        Group(int id, RngPattern first, RngPattern second) {
            super(id, first, second, first.nullable() && second.nullable());
        }
    }

    static final class After extends Binary {
        After(int id, RngPattern first, RngPattern second) {
            super(id, first, second, false);
        }
    }

    static final class OneOrMore extends RngPattern {
        final RngPattern content;

        OneOrMore(int id, RngPattern content) {
            super(id);
            this.content = content;
        }

        @Override
        boolean nullable() {
            return content.nullable();
        }
    }

    static final class List extends RngPattern {
        final RngPattern content;

        List(int id, RngPattern content) {
            super(id);
            this.content = content;
        }

        @Override
        boolean nullable() {
            return false;
        }
    }

    static final class Data extends RngPattern {
        final Datatype type;
        final RngPattern except;

        Data(int id, Datatype type, RngPattern except) {
            super(id);
            this.type = type;
            this.except = except;
        }

        @Override
        boolean nullable() {
            return false;
        }
    }

    static final class Value extends RngPattern {
        final Datatype type;
        final String literal;

        Value(int id, Datatype type, String literal) {
            super(id);
            this.type = type;
            this.literal = literal;
        }

        @Override
        boolean nullable() {
            return false;
        }
    }

    static final class Attribute extends RngPattern {
        final NameClass name;
        final RngPattern content;

        Attribute(int id, NameClass name, RngPattern content) {
            super(id);
            this.name = name;
            this.content = content;
        }

        @Override
        boolean nullable() {
            return false;
        }
    }

    /** An element; its content is set after creation, because definitions refer to themselves through elements. */
    static final class Element extends RngPattern {
        final NameClass name;
        RngPattern content;

        Element(int id, NameClass name) {
            super(id);
            this.name = name;
        }

        @Override
        boolean nullable() {
            return false;
        }
    }
}
