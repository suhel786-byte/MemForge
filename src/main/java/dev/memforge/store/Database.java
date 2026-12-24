package dev.memforge.store;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.HashSet;

/**
 * The key space: a map from key to value, plus an optional expiry time per key.
 *
 * <p><b>Not thread-safe.</b> It must only be used from the single command-execution thread (see
 * {@code CommandExecutor}). That design replaces per-key locking.
 *
 * <h2>Expiry</h2>
 * A key with a deadline (absolute time in milliseconds, from the injected {@link Clock}) is dead
 * from the moment {@code now >= deadline}. Dead keys are invisible: every method checks the key
 * first and deletes it if it is due (lazy expiry). {@link #size()} and {@link #keys()} first delete
 * all due keys, so they never include dead keys. {@link #removeExpired(int)} frees due keys that
 * nobody has touched, and is called periodically by the sweeper (active expiry).
 *
 * <p>Deadlines are indexed twice: by key (for lookups) and by time (for "which keys are due?"),
 * so finding due keys costs time proportional to the number found, not the number of keys.
 *
 * <p>{@link #put} keeps the deadline of a live key, because commands like INCR and APPEND must not
 * change a TTL. Commands that replace a value and drop its TTL (SET) call {@link #clearExpiry}.
 * {@link #remove} always drops the deadline.
 */
public final class Database {

    /** {@link #remainingMillis} result for a key that does not exist. */
    public static final long NO_SUCH_KEY = -2;
    /** {@link #remainingMillis} result for a key that exists but has no deadline. */
    public static final long NO_EXPIRY = -1;

    private final Clock clock;
    private final Map<Bytes, RedisValue> entries = new HashMap<>();
    private final Map<Bytes, Long> deadlines = new HashMap<>();
    private final NavigableMap<Long, Set<Bytes>> keysByDeadline = new TreeMap<>();

    public Database() {
        this(Clock.systemUTC());
    }

    public Database(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** The current time in milliseconds, from the same clock that decides expiry. */
    public long now() {
        return clock.millis();
    }

    // ---- values ----

    /** @return the value, or null if the key does not exist */
    public RedisValue get(Bytes key) {
        expireIfDue(key, now());
        return entries.get(key);
    }

    /**
     * Returns the value as the requested type.
     *
     * @return the value, or null if the key does not exist
     * @throws WrongTypeException if the key holds a different type
     */
    public <T extends RedisValue> T get(Bytes key, Class<T> type) {
        RedisValue value = get(key);
        if (value == null) {
            return null;
        }
        if (!type.isInstance(value)) {
            throw new WrongTypeException();
        }
        return type.cast(value);
    }

    /** Stores the value. A live key keeps its deadline. A new key has none. */
    public void put(Bytes key, RedisValue value) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(value);
        expireIfDue(key, now()); // a dead key's old deadline must not carry over
        entries.put(key, value);
    }

    /** Deletes the key and its deadline. @return true if the key existed (and was not dead) */
    public boolean remove(Bytes key) {
        expireIfDue(key, now());
        return removeEntry(key);
    }

    public boolean contains(Bytes key) {
        expireIfDue(key, now());
        return entries.containsKey(key);
    }

    /** The number of live keys. Deletes all due keys first, so dead keys are never counted. */
    public int size() {
        removeExpired(Integer.MAX_VALUE);
        return entries.size();
    }

    public void clear() {
        entries.clear();
        deadlines.clear();
        keysByDeadline.clear();
    }

    /** A snapshot of all live keys, in no particular order. */
    public List<Bytes> keys() {
        removeExpired(Integer.MAX_VALUE);
        return new ArrayList<>(entries.keySet());
    }

    // ---- expiry ----

    /**
     * Sets the deadline of an existing key, replacing any previous one.
     *
     * @param deadlineMillis absolute time, same scale as {@link #now()}
     * @return false if the key does not exist
     */
    public boolean setExpiry(Bytes key, long deadlineMillis) {
        expireIfDue(key, now());
        if (!entries.containsKey(key)) {
            return false;
        }
        clearDeadline(key);
        deadlines.put(key, deadlineMillis);
        keysByDeadline.computeIfAbsent(deadlineMillis, d -> new HashSet<>()).add(key);
        return true;
    }

    /** Removes the key's deadline. @return true if the key had one */
    public boolean clearExpiry(Bytes key) {
        expireIfDue(key, now());
        return clearDeadline(key);
    }

    /**
     * Time left before the key dies.
     *
     * @return {@link #NO_SUCH_KEY}, {@link #NO_EXPIRY}, or the remaining milliseconds (always above 0)
     */
    public long remainingMillis(Bytes key) {
        long now = now(); // read the clock once so the answer is consistent
        if (expireIfDue(key, now) || !entries.containsKey(key)) {
            return NO_SUCH_KEY;
        }
        Long deadline = deadlines.get(key);
        return deadline == null ? NO_EXPIRY : deadline - now;
    }

    /**
     * Deletes keys whose deadline has passed, earliest first.
     *
     * @param limit the most keys to delete in this call
     * @return how many keys were deleted
     */
    public int removeExpired(int limit) {
        long now = now();
        int removed = 0;
        while (removed < limit) {
            Map.Entry<Long, Set<Bytes>> earliest = keysByDeadline.firstEntry();
            if (earliest == null || earliest.getKey() > now) {
                break;
            }
            for (Bytes key : new ArrayList<>(earliest.getValue())) {
                if (removed >= limit) {
                    break;
                }
                removeEntry(key);
                removed++;
            }
        }
        return removed;
    }

    /** The number of stored keys including dead ones not yet deleted. For tests and monitoring. */
    public int rawSize() {
        return entries.size();
    }

    // ---- internals ----

    /** Deletes the key if its deadline has passed. @return true if it was deleted */
    private boolean expireIfDue(Bytes key, long now) {
        Long deadline = deadlines.get(key);
        if (deadline != null && now >= deadline) {
            removeEntry(key);
            return true;
        }
        return false;
    }

    private boolean removeEntry(Bytes key) {
        clearDeadline(key);
        return entries.remove(key) != null;
    }

    private boolean clearDeadline(Bytes key) {
        Long deadline = deadlines.remove(key);
        if (deadline == null) {
            return false;
        }
        Set<Bytes> sameDeadline = keysByDeadline.get(deadline);
        sameDeadline.remove(key);
        if (sameDeadline.isEmpty()) {
            keysByDeadline.remove(deadline);
        }
        return true;
    }
}
