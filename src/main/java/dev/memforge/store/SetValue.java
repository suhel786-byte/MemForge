package dev.memforge.store;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** A set of unique members that remembers insertion order. */
public final class SetValue implements RedisValue {

    private final Set<Bytes> members = new LinkedHashSet<>();

    /** @return true if the member was not already present */
    public boolean add(Bytes member) {
        return members.add(member);
    }

    /** @return true if the member was present */
    public boolean remove(Bytes member) {
        return members.remove(member);
    }

    public boolean contains(Bytes member) {
        return members.contains(member);
    }

    public int size() {
        return members.size();
    }

    public boolean isEmpty() {
        return members.isEmpty();
    }

    /** A snapshot in insertion order. */
    public List<Bytes> members() {
        return new ArrayList<>(members);
    }
}
