package dev.memforge.store;

import java.util.Arrays;

/**
 * An immutable sequence of bytes with content-based {@code equals} and {@code hashCode}, so it can
 * be used as a map key. Redis keys and values are arbitrary bytes, not text.
 */
public final class Bytes {

    public static final Bytes EMPTY = new Bytes(new byte[0]);

    private final byte[] data;
    private int hash; // cached; 0 means "not computed yet" (recomputing for a true 0 is harmless)

    private Bytes(byte[] data) {
        this.data = data;
    }

    /** Copies the array. Use when the caller may modify it later. */
    public static Bytes copyOf(byte[] source) {
        return new Bytes(source.clone());
    }

    /**
     * Uses the array without copying. The caller must never modify it afterwards.
     * Intended for arrays that nobody else holds, such as the payload of a decoded request.
     */
    public static Bytes wrap(byte[] source) {
        return new Bytes(source);
    }

    public int length() {
        return data.length;
    }

    /** Returns a copy, so the internal array cannot be modified. */
    public byte[] toByteArray() {
        return data.clone();
    }

    /** Returns this followed by {@code tail}, as a new instance. */
    public Bytes concat(Bytes tail) {
        byte[] result = Arrays.copyOf(data, data.length + tail.data.length);
        System.arraycopy(tail.data, 0, result, data.length, tail.data.length);
        return new Bytes(result);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Bytes that && Arrays.equals(data, that.data);
    }

    @Override
    public int hashCode() {
        int h = hash;
        if (h == 0) {
            h = Arrays.hashCode(data);
            hash = h;
        }
        return h;
    }

    /** Shows only the length: contents may be large or sensitive. */
    @Override
    public String toString() {
        return "Bytes[length=" + data.length + "]";
    }
}
