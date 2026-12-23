package dev.memforge.store;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * An ordered list with O(1) push and pop at both ends. Reading by position walks from the head,
 * so {@link #range} costs O(stop). Real Redis uses a linked list of compact blocks.
 */
public final class ListValue implements RedisValue {

    private final ArrayDeque<Bytes> items = new ArrayDeque<>();

    public void addFirst(Bytes element) {
        items.addFirst(element);
    }

    public void addLast(Bytes element) {
        items.addLast(element);
    }

    /** @return the removed element, or null if the list is empty */
    public Bytes removeFirst() {
        return items.pollFirst();
    }

    /** @return the removed element, or null if the list is empty */
    public Bytes removeLast() {
        return items.pollLast();
    }

    public int size() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    /**
     * Elements from {@code start} to {@code stop}, both inclusive, using Redis index rules:
     * negative indexes count from the end ({@code -1} is the last element), out-of-range indexes
     * are clamped, and an empty result is returned when the range selects nothing.
     */
    public List<Bytes> range(long start, long stop) {
        long length = items.size();
        if (start < 0) {
            start += length;
        }
        if (stop < 0) {
            stop += length;
        }
        if (start < 0) {
            start = 0;
        }
        if (start > stop || start >= length) {
            return List.of();
        }
        if (stop >= length) {
            stop = length - 1;
        }
        List<Bytes> result = new ArrayList<>((int) (stop - start + 1));
        long index = 0;
        for (Bytes element : items) {
            if (index > stop) {
                break;
            }
            if (index >= start) {
                result.add(element);
            }
            index++;
        }
        return result;
    }
}
