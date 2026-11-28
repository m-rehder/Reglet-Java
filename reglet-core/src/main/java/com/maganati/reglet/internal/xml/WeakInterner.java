package com.maganati.reglet.internal.xml;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Interns values by a string key and holds them weakly, as .NET's {@code XNamespace}/{@code XName} tables do: a value
 * stays unique while anything uses it and is freed afterwards, so names from foreign documents do not pile up.
 */
final class WeakInterner<V> {
    private final ConcurrentHashMap<String, Ref<V>> map = new ConcurrentHashMap<>();
    private final ReferenceQueue<V> queue = new ReferenceQueue<>();

    private static final class Ref<V> extends WeakReference<V> {
        final String key;

        Ref(String key, V value, ReferenceQueue<V> queue) {
            super(value, queue);
            this.key = key;
        }
    }

    V get(String key, Function<String, V> create) {
        expunge();
        while (true) {
            Ref<V> ref = map.get(key);
            V value = ref != null ? ref.get() : null;
            if (value != null) {
                return value;
            }
            V created = create.apply(key);
            Ref<V> fresh = new Ref<>(key, created, queue);
            if (ref == null ? map.putIfAbsent(key, fresh) == null : map.replace(key, ref, fresh)) {
                return created;
            }
        }
    }

    /** The number of entries, cleared ones included until they are expunged (for tests). */
    int size() {
        expunge();
        return map.size();
    }

    @SuppressWarnings("unchecked")
    private void expunge() {
        for (Ref<V> ref; (ref = (Ref<V>) queue.poll()) != null; ) {
            map.remove(ref.key, ref);
        }
    }
}
