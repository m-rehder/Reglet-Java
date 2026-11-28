package com.maganati.reglet.validation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntFunction;

/**
 * Creates patterns, shares equal ones and applies the simplifications of Clark's algorithm. A schema owns one factory
 * that is frozen once the schema is loaded; each validation derives its patterns in a child factory that reads the
 * schema's and keeps its own, so nothing grows across validations and validations run in parallel without a lock.
 */
final class RngPatterns {
    /** The most patterns one validation may derive; a document that needs more stops being checked. */
    static final int MAX_DERIVED = 400_000;

    private record Key(int kind, int first, int second) {}

    @FunctionalInterface
    private interface Create {
        RngPattern create(int id, RngPattern first, RngPattern second);
    }

    private final RngPatterns parent;
    private final Map<Key, RngPattern> shared = new HashMap<>();
    private final Map<String, RngPattern> leaves = new HashMap<>();
    private final int first;
    private int next;

    final RngPattern empty;
    final RngPattern notAllowed;
    final RngPattern text;

    RngPatterns() {
        parent = null;
        empty = new RngPattern.Empty(next++);
        notAllowed = new RngPattern.NotAllowed(next++);
        text = new RngPattern.Text(next++);
        first = 0;
    }

    /** A child factory for one validation: it shares the parent's patterns and keeps the ones it derives. */
    RngPatterns(RngPatterns parent) {
        this.parent = parent;
        empty = parent.empty;
        notAllowed = parent.notAllowed;
        text = parent.text;
        first = next = parent.next;
    }

    /** Thrown when one validation derives more than {@link #MAX_DERIVED} patterns. */
    static final class BudgetExceededException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BudgetExceededException() {
            super(null, null, false, false);
        }
    }

    /** How many patterns this factory has created (with its parent's); for tests. */
    int count() {
        return next;
    }

    RngPattern choice(RngPattern a, RngPattern b) {
        if (a instanceof RngPattern.NotAllowed || a == b) {
            return b;
        }
        if (b instanceof RngPattern.NotAllowed) {
            return a;
        }
        // A flat, ordered set of alternatives keeps equal choices equal, so the caches stay small.
        TreeMap<Integer, RngPattern> items = new TreeMap<>();
        collect(a, items);
        collect(b, items);
        List<RngPattern> list = new ArrayList<>(items.values());
        RngPattern result = list.get(list.size() - 1);
        for (int index = list.size() - 2; index >= 0; index--) {
            result = shared(1, list.get(index), result, RngPattern.Choice::new);
        }
        return result;
    }

    private static void collect(RngPattern pattern, TreeMap<Integer, RngPattern> items) {
        if (pattern instanceof RngPattern.Choice choice) {
            collect(choice.first, items);
            collect(choice.second, items);
        } else {
            items.put(pattern.id, pattern);
        }
    }

    RngPattern group(RngPattern a, RngPattern b) {
        if (a instanceof RngPattern.NotAllowed || b instanceof RngPattern.NotAllowed) {
            return notAllowed;
        }
        if (a instanceof RngPattern.Empty) {
            return b;
        }
        return b instanceof RngPattern.Empty ? a : shared(2, a, b, RngPattern.Group::new);
    }

    RngPattern interleave(RngPattern a, RngPattern b) {
        if (a instanceof RngPattern.NotAllowed || b instanceof RngPattern.NotAllowed) {
            return notAllowed;
        }
        if (a instanceof RngPattern.Empty) {
            return b;
        }
        return b instanceof RngPattern.Empty ? a : shared(3, a, b, RngPattern.Interleave::new);
    }

    RngPattern after(RngPattern a, RngPattern b) {
        return a instanceof RngPattern.NotAllowed || b instanceof RngPattern.NotAllowed ? notAllowed : shared(4, a, b, RngPattern.After::new);
    }

    RngPattern oneOrMore(RngPattern content) {
        return content instanceof RngPattern.NotAllowed || content instanceof RngPattern.Empty
                ? content
                : shared(5, content, content, (id, a, unused) -> new RngPattern.OneOrMore(id, a));
    }

    RngPattern list(RngPattern content) {
        return content instanceof RngPattern.NotAllowed ? notAllowed : shared(6, content, content, (id, a, unused) -> new RngPattern.List(id, a));
    }

    RngPattern attribute(NameClass name, RngPattern content) {
        return new RngPattern.Attribute(nextId(), name, content);
    }

    RngPattern.Element element(NameClass name) {
        return new RngPattern.Element(nextId(), name);
    }

    RngPattern data(Datatype type, RngPattern except) {
        return leaf("d|" + type.key() + "|" + (except != null ? Integer.toString(except.id) : ""), id -> new RngPattern.Data(id, type, except));
    }

    RngPattern value(Datatype type, String value) {
        return leaf("v|" + type.key() + "|" + value, id -> new RngPattern.Value(id, type, value));
    }

    private RngPattern shared(int kind, RngPattern a, RngPattern b, Create create) {
        Key key = new Key(kind, a.id, b.id);
        if (parent != null) {
            RngPattern inherited = parent.shared.get(key);
            if (inherited != null) {
                return inherited;
            }
        }
        RngPattern pattern = shared.get(key);
        if (pattern == null) {
            pattern = create.create(nextId(), a, b);
            shared.put(key, pattern);
        }
        return pattern;
    }

    private RngPattern leaf(String key, IntFunction<RngPattern> create) {
        if (parent != null) {
            RngPattern inherited = parent.leaves.get(key);
            if (inherited != null) {
                return inherited;
            }
        }
        RngPattern pattern = leaves.get(key);
        if (pattern == null) {
            pattern = create.apply(nextId());
            leaves.put(key, pattern);
        }
        return pattern;
    }

    private int nextId() {
        if (parent != null && next - first >= MAX_DERIVED) {
            throw new BudgetExceededException();
        }
        return next++;
    }
}
