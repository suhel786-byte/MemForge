# Design Decisions

Architecture Decision Records for MemForge. Each record states the problem, the choice, alternatives considered, and consequences.

Status values: Proposed, Accepted, Superseded.

---

## ADR-001: Concurrency model

Status: Accepted (both models implemented: single command thread in M4, NIO event loop in M7)

**Problem.** The server must handle many clients while keeping shared data correct.

**Decision.** Start with thread-per-client using Java 21 virtual threads and blocking I/O. Every command runs through one serialized command executor, so commands are atomic and the data needs no per-key locks. At M7, add an NIO `Selector` event-loop server behind the same executor and benchmark both.

**Alternatives.**
- Thread-per-client with fine-grained locking: more parallelism, but harder to reason about and easy to get wrong.
- Event loop from the start: matches Redis, but partial-read handling adds difficulty before the protocol is understood.
- NIO I/O threads plus one executor thread: reasonable middle ground, kept as a possible later variant.

**Consequences.** Single-writer execution caps command throughput at one core, as in Redis. In return, atomicity of single commands, `MULTI/EXEC`, and AOF ordering come for free.

**Outcome (M7).** Both models exist and pass the same 29-test integration suite.

| | Blocking server (`TcpServer`) | Event-loop server (`NioServer`) |
|---|---|---|
| Threads | One virtual thread per client, plus one command thread | One thread for everything |
| Command execution | Client thread hands each request to the command thread and waits | Inline on the loop thread |
| Cost per client | A thread and a queue handoff per request | A buffer and a reply queue |
| Slow reader | Its own thread blocks in `write()`, others unaffected | The loop must queue output and apply backpressure |
| Hard parts | Shutdown ordering | Partial writes, interest-set management, never blocking |
| Code size | 219 lines (including comments) | 389 lines (including comments) |

No performance numbers are claimed. M12 will measure both under the same workload. The expected difference is the thread handoff per request, which the event loop avoids.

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

Status: Accepted for writing (M8). Loading and rewrite are M9.

**Problem.** In-memory data is lost on restart.

**Decision.**
- After a write command succeeds, append it to the file in RESP form. Replay later runs the file through the normal dispatcher.
- A command is a write if `Command.isWrite()` says so. The default is the request as received. A command can say what to log instead (`ClientSession.propagateAs`) or that there is nothing to log (`propagateNothing`).
- Relative times are logged as absolute: `EXPIRE`/`PEXPIRE` and `SET ... EX|PX` become `PEXPIREAT`. This adds the command `PEXPIREAT`.
- One request's records are appended as one unit.
- `fsync` policies `always`, `everysec` (default) and `no`. Persistence is opt-in with `--aof <file>`.
- The log is written on the thread that runs commands, so file order equals execution order.
- Failure is sticky. After a failed write or sync, write commands are refused with `MISCONF` before they run, reads keep working, and recovery is a restart.

**Alternatives.**
- Snapshot only: simpler, but loses all writes since the last snapshot. Explored in M9 as a complement.
- A custom binary log: smaller, but replay would need a second code path.
- Log only commands that changed something (as Redis does with its dirty counter): a smaller file, but needs every command to report a change. Logging as received is correct because replay reaches the same state. `SET` and `EXPIRE`, which have the most complex arguments, do report.
- Retry after a failed write: a failed write may leave half a record, and a later record would then corrupt the file.
- Write on a separate thread: moves disk latency off the command thread, but then file order needs extra care and the reply could precede the write.

**Consequences.**
- Reads and failed commands never reach the file. A forgotten `isWrite()` would silently lose data, so `WriteClassificationTest` makes every command declare itself.
- `fsync always` and the file write run on the command thread and block all clients while they run. The M12 benchmark will measure the cost.
- If the write fails after the command ran, the change exists only in memory and the client is told so.
- Loading has a trap that M9 must handle: replay runs later than the original commands, so deadlines in the log may already have passed. Expiry must be off during loading, or a later command could recreate a key without its TTL.

---

## ADR-007: No third-party dependencies in core

Status: Accepted

**Decision.** The server uses only the JDK. JUnit 5 is used for tests. A Redis client library may be added as a test-only dependency if the user agrees.

**Consequences.** More code to write, which supports the learning goal.

---

## ADR-008: Run commands inline on the event-loop thread

Status: Accepted

**Problem.** The event-loop server must decide where commands run: on the loop thread, or on a separate command thread as in the blocking server.

**Decision.** Run them inline on the loop thread. That thread is then the only one that touches the `Database`. Work from other threads, such as the expiry sweeper, is queued with `NioServer.execute(Runnable)`, which wakes the selector, and runs on the loop thread. `CommandExecutor` and `NioServer` both implement `java.util.concurrent.Executor`, so `ExpirySweeper` works with either.

**Alternatives.** Hand each command to `CommandExecutor` and send the reply back asynchronously. That reuses existing code but needs a completion callback, a selector wake-up per reply, and a thread handoff per command.

**Consequences.** A slow command, such as `KEYS` on a large database, stalls all clients, exactly as in Redis. Handlers must never block. The same dispatcher, commands and sweeper serve both servers without change.
