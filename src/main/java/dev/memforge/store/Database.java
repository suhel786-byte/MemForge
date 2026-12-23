package dev.memforge.store;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The key space: a map from key to value.
 *
 * <p><b>Not thread-safe.</b> It must only be used from the single command-execution thread (see
 * {@code CommandExecutor}). That design replaces per-key locking.
 */
public final class Database {

    private final Map<Bytes, RedisValue> entries = new HashMap<>();

    /** @return the value, or null if the key does not exist */
    public RedisValue get(Bytes key) {
        return entries.get(key);
    }

    public void put(Bytes key, RedisValue value) {
        entries.put(Objects.requireNonNull(key), Objects.requireNonNull(value));
    }

    /** @return true if the key existed */
    public boolean remove(Bytes key) {
        return entries.remove(key) != null;
    }

    public boolean contains(Bytes key) {
        return entries.containsKey(key);
    }

    public int size() {
        return entries.size();
    }

    public void clear() {
        entries.clear();
    }

    /** A snapshot of all keys, in no particular order. */
    public List<Bytes> keys() {
        return new ArrayList<>(entries.keySet());
    }
}
