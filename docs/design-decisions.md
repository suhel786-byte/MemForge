# Design Decisions

Architecture Decision Records for MemForge. Each record states the problem, the choice, alternatives considered, and consequences.

Status values: Proposed, Accepted, Superseded.

---

## ADR-001: Concurrency model

Status: Accepted (executor implemented in M4; NIO event loop still planned for M7)

**Problem.** The server must handle many clients while keeping shared data correct.

**Decision.** Start with thread-per-client using Java 21 virtual threads and blocking I/O. Every command runs through one serialized command executor, so commands are atomic and the data needs no per-key locks. At M7, add an NIO `Selector` event-loop server behind the same executor and benchmark both.

**Alternatives.**
- Thread-per-client with fine-grained locking: more parallelism, but harder to reason about and easy to get wrong.
- Event loop from the start: matches Redis, but partial-read handling adds difficulty before the protocol is understood.
- NIO I/O threads plus one executor thread: reasonable middle ground, kept as a possible later variant.

**Consequences.** Single-writer execution caps command throughput at one core, as in Redis. In return, atomicity of single commands, `MULTI/EXEC`, and AOF ordering come for free.

---

## ADR-002: Incremental RESP decoder

Status: Accepted

**Problem.** TCP is a byte stream. A request may arrive in pieces, or several may arrive together.

**Decision.** The decoder reads from a buffer and returns either a complete frame or "need more bytes", without consuming partial data.

**Alternatives.** Blocking reads that wait for a whole frame: simpler, but ties the decoder to the blocking model and blocks the later event-loop design.

**Consequences.** Slightly more code. The decoder works unchanged in both concurrency models and is easy to unit test with split input.

---

## ADR-003: Binary-safe keys and values

Status: Accepted

**Problem.** Redis keys and values are arbitrary bytes, not text.

**Decision.** Use `byte[]` wrapped in a `Bytes` class that defines `equals`, `hashCode`, and a defensive-copy policy. Convert to `String` only where a command needs text, such as command names.

**Alternatives.** Use `String`: simpler, but corrupts non-UTF-8 data and has charset pitfalls.

**Consequences.** More wrapper code. Correct behavior for binary data.

---

## ADR-004: Sealed value types and typed lookup

Status: Accepted

**Problem.** A key holds one of several value types, and commands must reject the wrong type with `WRONGTYPE`.

**Decision.** A sealed interface `RedisValue` permits `StringValue`, `ListValue`, `HashValue`, `SetValue`. Commands read values with `Database.get(key, Type.class)`, which returns null for a missing key and throws `WrongTypeException` for any other type. The dispatcher converts that exception into the `WRONGTYPE` reply. Only code that must name every type, such as `TYPE`, uses an exhaustive `switch`.

**Alternatives.**
- Store `Object` and cast: unchecked and error-prone.
- An exhaustive `switch` in every command (the first plan, in M4): the compiler flags each command when a type is added, but every command repeats the same `WRONGTYPE` cases, and a mistake in one of them is easy to make.

**Consequences.** A command written before a type existed rejects that type by default, which is the safe outcome. The compiler no longer lists the commands to review when a type is added, so each new type needs tests that run every typed command against it. `WrongTypeTest` does this. The exception carries no stack trace, since it is a normal client error.

---

## ADR-005: Expiration strategy

Status: Accepted

**Problem.** Expired keys must stop being visible and must eventually free memory.

**Decision.**
- Time comes from an injected `java.time.Clock`. A key is dead when `now >= deadline`.
- Lazy expiry: every `Database` accessor deletes a due key before using it.
- Exact counts: `size()` and `keys()` delete all due keys first, so `DBSIZE`, `KEYS` and `EXISTS` never include dead keys.
- Active expiry: a timer queues a batch of deletions every 100 ms. The batch runs on the command thread, because only that thread may use the `Database`. A full batch queues the next one behind waiting client requests.
- Deadlines are indexed by key and by time (a `TreeMap` from deadline to keys). Finding due keys costs time proportional to the number found.

**Alternatives.**
- Per-key timers: costly with many keys, and they would run off the command thread.
- Sweep only: expired keys stay visible between sweeps.
- Random sampling of keys with a TTL, as Redis does: Redis needs it because its hash table has no order. A sorted index is exact and simpler to test.
- Counting not-yet-swept keys in `DBSIZE`, as Redis does: cheaper, but the numbers look wrong and tests cannot assert exact values.

**Consequences.** Visibility is exact. Memory for untouched keys is reclaimed within about one sweep interval. Tests are deterministic with a fake clock. The cost is a second index: more memory per key with a TTL, and an O(log n) update when a deadline changes. `put` keeps a live key's deadline, so commands that must drop a TTL (`SET`) do so explicitly.

---

## ADR-006: AOF design

Status: Proposed

**Problem.** In-memory data is lost on restart.

**Decision.** After a mutation succeeds, append its RESP form to the AOF. On startup, replay the file through the normal command dispatcher. Offer `fsync` policies `always`, `everysec`, `no`. Log relative TTLs as absolute timestamps. Tolerate a truncated final record on replay.

**Alternatives.** Snapshot only: simpler, but loses data since the last snapshot. A custom binary log: smaller, but replay needs separate code. Both snapshot and rewrite are explored at M9.

**Consequences.** Replay reuses the command code path. The log grows without bound until a rewrite is implemented.

---

## ADR-007: No third-party dependencies in core

Status: Accepted

**Decision.** The server uses only the JDK. JUnit 5 is used for tests. A Redis client library may be added as a test-only dependency if the user agrees.

**Consequences.** More code to write, which supports the learning goal.
