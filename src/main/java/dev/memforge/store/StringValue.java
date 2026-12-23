package dev.memforge.store;

import java.util.Objects;

/** A binary-safe string value. */
public record StringValue(Bytes value) implements RedisValue {

    public StringValue {
        Objects.requireNonNull(value, "value");
    }
}
