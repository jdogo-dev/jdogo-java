package com.jdogo.core.doc;

import java.io.Serializable;
import java.util.*;

/**
 * Ultra-lightweight, zero-copy {@link Map} implementation backed by a shared {@link RowSchema},
 * a flat {@code Object[]} array, and a bitmask of present fields.
 *
 * <p>Constructed in O(1) time per row with zero hashing and zero node allocation.
 * Distinguishes between null values and absent keys for 100% lossless fidelity.
 */
public final class SchemaRowMap extends AbstractMap<String, Object> implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final class RowSchema implements Serializable {
        private static final long serialVersionUID = 2L;

        final String[] names;
        final int[] table;
        final int mask;

        public RowSchema(String[] names) {
            this.names = names.clone();
            if (names.length <= 8) {
                this.table = null;
                this.mask = 0;
            } else {
                int capacity = 16;
                while (capacity < names.length * 2) {
                    capacity <<= 1;
                }
                this.mask = capacity - 1;
                this.table = new int[capacity];
                for (int i = 0; i < names.length; i++) {
                    int h = (names[i].hashCode() & 0x7fffffff) & mask;
                    while (table[h] != 0) {
                        h = (h + 1) & mask;
                    }
                    table[h] = i + 1; // 1-based index
                }
            }
        }

        public int size() {
            return names.length;
        }

        public String name(int index) {
            return names[index];
        }

        public int indexOf(String name) {
            if (name == null) return -1;
            if (names.length <= 8) {
                for (int i = 0; i < names.length; i++) {
                    if (name.equals(names[i])) return i;
                }
                return -1;
            }
            int h = (name.hashCode() & 0x7fffffff) & mask;
            while (true) {
                int entry = table[h];
                if (entry == 0) return -1;
                if (name.equals(names[entry - 1])) return entry - 1;
                h = (h + 1) & mask;
            }
        }
    }

    final RowSchema schema;
    final Object[] values;
    long presentMask;
    final BitSet largeMask;
    Map<String, Object> extra; // For dynamically added keys not in schema

    public SchemaRowMap(RowSchema schema, Object[] values, long presentMask) {
        this.schema = schema;
        this.values = values;
        this.presentMask = presentMask;
        this.largeMask = null;
    }

    public SchemaRowMap(RowSchema schema, Object[] values, BitSet largeMask) {
        this.schema = schema;
        this.values = values;
        this.presentMask = -1L;
        this.largeMask = largeMask;
    }

    public boolean isPresent(int index) {
        if (index < 0 || index >= schema.names.length) return false;
        if (largeMask != null) return largeMask.get(index);
        return index < 64 && ((presentMask & (1L << index)) != 0);
    }

    public RowSchema schema() {
        return schema;
    }

    /**
     * True when every schema field is present and no key was added outside the schema. Only such
     * a row can be read by schema index as if it were a full row: a decoded sparse row shares its
     * schema with rows that have other fields.
     */
    public boolean isFull() {
        if (extra != null && !extra.isEmpty()) return false;
        int n = schema.names.length;
        if (largeMask != null) return largeMask.cardinality() == n;
        if (n > 64) return false;
        long all = n == 64 ? -1L : (1L << n) - 1;
        return (presentMask & all) == all;
    }

    public Object[] rawValues() {
        return values;
    }

    @Override
    public int size() {
        int count = 0;
        if (largeMask != null) {
            count = largeMask.cardinality();
        } else {
            count = Long.bitCount(presentMask & ((1L << Math.min(schema.names.length, 64)) - 1));
        }
        if (extra != null) count += extra.size();
        return count;
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public boolean containsKey(Object key) {
        if (key instanceof String s) {
            int idx = schema.indexOf(s);
            if (idx >= 0) return isPresent(idx);
        }
        return extra != null && extra.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        for (int i = 0; i < schema.names.length; i++) {
            if (isPresent(i) && Objects.equals(values[i], value)) return true;
        }
        return extra != null && extra.containsValue(value);
    }

    @Override
    public Object get(Object key) {
        if (key instanceof String s) {
            int idx = schema.indexOf(s);
            if (idx >= 0 && isPresent(idx)) {
                return values[idx];
            }
        }
        return extra != null ? extra.get(key) : null;
    }

    @Override
    public Object put(String key, Object value) {
        int idx = schema.indexOf(key);
        if (idx >= 0) {
            Object old = isPresent(idx) ? values[idx] : null;
            values[idx] = value;
            if (largeMask != null) {
                largeMask.set(idx);
            } else if (idx < 64) {
                presentMask |= (1L << idx);
            }
            return old;
        }
        if (extra == null) extra = new LinkedHashMap<>();
        return extra.put(key, value);
    }

    @Override
    public Object remove(Object key) {
        if (key instanceof String s) {
            int idx = schema.indexOf(s);
            if (idx >= 0 && isPresent(idx)) {
                Object old = values[idx];
                values[idx] = null;
                if (largeMask != null) {
                    largeMask.clear(idx);
                } else if (idx < 64) {
                    presentMask &= ~(1L << idx);
                }
                return old;
            }
        }
        return extra != null ? extra.remove(key) : null;
    }

    @Override
    public void clear() {
        Arrays.fill(values, null);
        presentMask = 0L;
        if (largeMask != null) largeMask.clear();
        if (extra != null) extra.clear();
    }

    @Override
    public Set<String> keySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<String> iterator() {
                return new Iterator<>() {
                    int i = findNext(0);
                    final Iterator<String> extraIt = extra != null ? extra.keySet().iterator() : null;

                    private int findNext(int from) {
                        while (from < schema.names.length && !isPresent(from)) from++;
                        return from;
                    }

                    @Override
                    public boolean hasNext() {
                        if (i < schema.names.length) return true;
                        return extraIt != null && extraIt.hasNext();
                    }

                    @Override
                    public String next() {
                        if (i < schema.names.length) {
                            String k = schema.names[i];
                            i = findNext(i + 1);
                            return k;
                        }
                        if (extraIt != null) return extraIt.next();
                        throw new NoSuchElementException();
                    }
                };
            }

            @Override
            public int size() {
                return SchemaRowMap.this.size();
            }

            @Override
            public boolean contains(Object o) {
                return containsKey(o);
            }
        };
    }

    @Override
    public Collection<Object> values() {
        return new AbstractCollection<>() {
            @Override
            public Iterator<Object> iterator() {
                return new Iterator<>() {
                    int i = findNext(0);
                    final Iterator<Object> extraIt = extra != null ? extra.values().iterator() : null;

                    private int findNext(int from) {
                        while (from < schema.names.length && !isPresent(from)) from++;
                        return from;
                    }

                    @Override
                    public boolean hasNext() {
                        if (i < schema.names.length) return true;
                        return extraIt != null && extraIt.hasNext();
                    }

                    @Override
                    public Object next() {
                        if (i < schema.names.length) {
                            Object v = values[i];
                            i = findNext(i + 1);
                            return v;
                        }
                        if (extraIt != null) return extraIt.next();
                        throw new NoSuchElementException();
                    }
                };
            }

            @Override
            public int size() {
                return SchemaRowMap.this.size();
            }
        };
    }

    @Override
    public Set<Entry<String, Object>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Entry<String, Object>> iterator() {
                return new Iterator<>() {
                    int i = findNext(0);
                    final Iterator<Entry<String, Object>> extraIt = extra != null ? extra.entrySet().iterator() : null;

                    private int findNext(int from) {
                        while (from < schema.names.length && !isPresent(from)) from++;
                        return from;
                    }

                    @Override
                    public boolean hasNext() {
                        if (i < schema.names.length) return true;
                        return extraIt != null && extraIt.hasNext();
                    }

                    @Override
                    public Entry<String, Object> next() {
                        if (i < schema.names.length) {
                            final int curr = i;
                            i = findNext(curr + 1);
                            final String k = schema.names[curr];
                            return new Entry<>() {
                                @Override public String getKey() { return k; }
                                @Override public Object getValue() { return values[curr]; }
                                @Override public Object setValue(Object value) {
                                    Object old = values[curr];
                                    values[curr] = value;
                                    return old;
                                }
                                @Override public boolean equals(Object o) {
                                    if (o instanceof Entry<?, ?> e) {
                                        return Objects.equals(k, e.getKey()) && Objects.equals(values[curr], e.getValue());
                                    }
                                    return false;
                                }
                                @Override public int hashCode() {
                                    return Objects.hashCode(k) ^ Objects.hashCode(values[curr]);
                                }
                                @Override public String toString() {
                                    return k + "=" + values[curr];
                                }
                            };
                        }
                        if (extraIt != null) return extraIt.next();
                        throw new NoSuchElementException();
                    }
                };
            }

            @Override
            public int size() {
                return SchemaRowMap.this.size();
            }
        };
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (o instanceof SchemaRowMap other && other.schema == this.schema && this.extra == null && other.extra == null) {
            if (this.largeMask == null && other.largeMask == null) {
                if (this.presentMask != other.presentMask) return false;
            } else if (this.largeMask != null && other.largeMask != null) {
                if (!this.largeMask.equals(other.largeMask)) return false;
            } else {
                return false;
            }
            return Arrays.deepEquals(this.values, other.values);
        }
        return super.equals(o);
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }
}
