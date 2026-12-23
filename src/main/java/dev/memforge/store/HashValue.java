package dev.memforge.store;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Field-to-value map that remembers insertion order. */
public final class HashValue implements RedisValue {

    private final Map<Bytes, Bytes> fields = new LinkedHashMap<>();

    /** @return true if the field is new, false if an existing field was overwritten */
    public boolean put(Bytes field, Bytes value) {
        return fields.put(field, value) == null;
    }

    /** @return the value, or null if the field does not exist */
    public Bytes get(Bytes field) {
        return fields.get(field);
    }

    /** @return true if the field existed */
    public boolean remove(Bytes field) {
        return fields.remove(field) != null;
    }

    public boolean containsField(Bytes field) {
        return fields.containsKey(field);
    }

    public int size() {
        return fields.size();
    }

    public boolean isEmpty() {
        return fields.isEmpty();
    }

    /** A read-only view in insertion order. */
    public Map<Bytes, Bytes> asMap() {
        return Collections.unmodifiableMap(fields);
    }
}
