package io.github.mrehder.reglet.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Resolves styles over their parent chains ({@code w:basedOn}, {@code style:parent-style-name}) once
 * each, iteratively and memoized: a crafted long chain neither exhausts the stack nor costs quadratic
 * time. The result for a key equals the recursive definition
 * {@code resolve(k) = combine(resolve(parent(k)) ?? base, k)} with a per-key cycle guard. Internal API.
 */
public final class StyleChain {
    /** The answer of a stop function: whether the walk stops at a key and with which value. */
    public record Stop<T>(boolean stops, T value) {}

    private StyleChain() {}

    /** Resolves every key; a key without a link resolves to {@code baseValue}. */
    public static <T> Map<String, T> resolveAll(Iterable<String> keys, Function<String, String> parent, Predicate<String> has,
        T baseValue, BiFunction<T, String, T> combine) {
        return resolveAll(keys, parent, has, baseValue, combine, null);
    }

    /** Resolves every key; {@code stop} (nullable) may end a walk at a key with a given value. */
    public static <T> Map<String, T> resolveAll(Iterable<String> keys, Function<String, String> parent, Predicate<String> has,
        T baseValue, BiFunction<T, String, T> combine, Function<String, Stop<T>> stop) {
        // memo holds results that do not depend on where a walk starts and can seed other walks;
        // the root of a walk that hit a cycle only goes into result.
        Map<String, T> memo = new HashMap<>();
        Map<String, T> result = new LinkedHashMap<>();
        for (String key : keys) {
            if (result.containsKey(key)) {
                continue;
            }
            if (!has.test(key)) {
                result.put(key, baseValue);
                continue;
            }
            List<String> path = new ArrayList<>(List.of(key));
            Set<String> onPath = new HashSet<>(Set.of(key));
            T start = baseValue;
            boolean cycle = false;
            String current = key;
            String next;
            while ((next = parent.apply(current)) != null) {
                Stop<T> stopped = stop == null ? null : stop.apply(next);
                if (stopped != null && stopped.stops()) {
                    start = stopped.value();
                    break;
                }
                if (memo.containsKey(next)) {
                    start = memo.get(next);
                    break;
                }
                if (!has.test(next)) {
                    break;
                }
                if (!onPath.add(next)) {
                    cycle = true;
                    break;
                }
                path.add(next);
                current = next;
            }
            T value = start;
            for (int index = path.size() - 1; index >= 0; index--) {
                value = combine.apply(value, path.get(index));
                // Inside a cycle the result depends on where the walk started; keep only the root.
                if (!cycle) {
                    memo.put(path.get(index), value);
                    result.put(path.get(index), value);
                }
            }
            result.put(key, value);
        }
        return result;
    }

    /** Whether the chain of any key ends at a missing parent or in a cycle (a linear walk over all keys). */
    public static boolean hasBrokenChain(Iterable<String> keys, Function<String, String> parent, Predicate<String> has) {
        // 1 = on the current walk, 2 = finished.
        Map<String, Integer> state = new HashMap<>();
        for (String key : keys) {
            if (state.containsKey(key) || !has.test(key)) {
                continue;
            }
            List<String> path = new ArrayList<>();
            String current = key;
            boolean broken = false;
            while (true) {
                state.put(current, 1);
                path.add(current);
                String next = parent.apply(current);
                if (next == null) {
                    break;
                }
                Integer seen = state.get(next);
                if (!has.test(next) || (seen != null && seen == 1)) {
                    broken = true;
                    break;
                }
                if (seen != null && seen == 2) {
                    break;
                }
                current = next;
            }
            if (broken) {
                return true;
            }
            for (String node : path) {
                state.put(node, 2);
            }
        }
        return false;
    }
}
