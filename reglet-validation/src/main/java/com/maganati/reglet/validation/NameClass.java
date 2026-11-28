package com.maganati.reglet.validation;

import java.util.ArrayList;
import java.util.List;

/** A RELAX NG name class (ISO/IEC 19757-2, 4.16). */
abstract sealed class NameClass {
    abstract boolean contains(QualifiedName name);

    /** The names this class lists explicitly, for messages. */
    abstract List<QualifiedName> names();

    static final class Single extends NameClass {
        final QualifiedName name;

        Single(QualifiedName name) {
            this.name = name;
        }

        @Override
        boolean contains(QualifiedName candidate) {
            return candidate.equals(name);
        }

        @Override
        List<QualifiedName> names() {
            return List.of(name);
        }
    }

    static final class Any extends NameClass {
        private final NameClass except;

        Any(NameClass except) {
            this.except = except;
        }

        @Override
        boolean contains(QualifiedName name) {
            return except == null || !except.contains(name);
        }

        @Override
        List<QualifiedName> names() {
            return List.of();
        }
    }

    static final class Namespace extends NameClass {
        private final String ns;
        private final NameClass except;

        Namespace(String ns, NameClass except) {
            this.ns = ns;
            this.except = except;
        }

        @Override
        boolean contains(QualifiedName name) {
            return name.namespace().equals(ns) && (except == null || !except.contains(name));
        }

        @Override
        List<QualifiedName> names() {
            return List.of();
        }
    }

    static final class Choice extends NameClass {
        private final NameClass first;
        private final NameClass second;

        Choice(NameClass first, NameClass second) {
            this.first = first;
            this.second = second;
        }

        @Override
        boolean contains(QualifiedName name) {
            return first.contains(name) || second.contains(name);
        }

        @Override
        List<QualifiedName> names() {
            List<QualifiedName> result = new ArrayList<>(first.names());
            result.addAll(second.names());
            return result;
        }
    }
}
