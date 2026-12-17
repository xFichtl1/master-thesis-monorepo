/*
 * Read-only set stored as sorted int ids into a Table shared by many sets. The coverage records of
 * one load repeat the same methods thousands of times, so one LinkedHashSet of keys per record does
 * not fit any heap, but an int per entry does.
 */
package org.hyrts.next.core.model;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

public final class CompactSet<K> extends AbstractSet<K> {

    private final Table<K> table;
    private final int[] ids;

    private CompactSet(Table<K> table, int[] ids) {
        this.table = table;
        this.ids = ids;
    }

    /** The set of {@code ids}, which must come from {@code table}. Duplicates are dropped. */
    public static <K> CompactSet<K> of(Table<K> table, int[] ids) {
        int[] sorted = ids.clone();
        Arrays.sort(sorted);
        int n = 0;
        for (int i = 0; i < sorted.length; i++) {
            if (n == 0 || sorted[n - 1] != sorted[i]) {
                sorted[n++] = sorted[i];
            }
        }
        return new CompactSet<>(table, n == sorted.length ? sorted : Arrays.copyOf(sorted, n));
    }

    @Override
    public boolean contains(Object o) {
        int id = table.idOf(o);
        return id >= 0 && Arrays.binarySearch(ids, id) >= 0;
    }

    @Override
    public int size() {
        return ids.length;
    }

    @Override
    public Iterator<K> iterator() {
        return new Iterator<K>() {
            private int next;

            @Override
            public boolean hasNext() {
                return next < ids.length;
            }

            @Override
            public K next() {
                if (next >= ids.length) {
                    throw new NoSuchElementException();
                }
                return table.key(ids[next++]);
            }
        };
    }

    /** Assigns each distinct key a dense int id. The shared half of every CompactSet over it. */
    public static final class Table<K> {

        private final Map<K, Integer> ids = new HashMap<>();
        private final List<K> keys = new ArrayList<>();

        /** The id of {@code key}, adding it if new. */
        public int intern(K key) {
            Integer id = ids.get(key);
            if (id == null) {
                id = keys.size();
                ids.put(key, id);
                keys.add(key);
            }
            return id;
        }

        /** The table's own instance equal to {@code key}, adding it if new. */
        public K canonical(K key) {
            return keys.get(intern(key));
        }

        int idOf(Object key) {
            Integer id = ids.get(key);
            return id == null ? -1 : id;
        }

        K key(int id) {
            return keys.get(id);
        }
    }
}
