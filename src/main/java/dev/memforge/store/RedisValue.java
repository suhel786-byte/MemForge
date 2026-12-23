package dev.memforge.store;

/**
 * A value stored under a key.
 *
 * <p>Collection values ({@link ListValue}, {@link HashValue}, {@link SetValue}) are mutable and, like
 * {@link Database}, must only be used from the command thread.
 *
 * <p>Commands should read values with {@link Database#get(Bytes, Class)}. A key holding a different
 * type is then rejected with {@code WRONGTYPE} by default, including types added later. Code that
 * must name every type, such as {@code TYPE}, uses an exhaustive {@code switch}, so the compiler
 * reports it when a type is added.
 */
public sealed interface RedisValue permits StringValue, ListValue, HashValue, SetValue {}
