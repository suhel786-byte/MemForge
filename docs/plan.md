# MemForge Master Plan

This document is the full plan for MemForge. It describes what we are building, how it is structured, the decisions made so far, and the order of work. It is a plan, not a status report. For current status see [progress.md](progress.md).

## 1. What we are building

A Redis-compatible, in-memory key-value database server written from scratch in Java 21. It accepts TCP connections, speaks a subset of RESP (the Redis protocol), stores typed values in memory, supports key expiry, and can persist and recover its data through an Append-Only File (AOF).

Primary goal: learn database internals (networking, protocols, data structures, concurrency, persistence) by building each piece explicitly.

Success criteria:
- `redis-cli` and a standard Redis client library can connect and run the supported commands.
- Supported commands behave as documented in our command table, verified by automated tests.
- Data written with AOF enabled survives a restart.
- Benchmarks are reproducible and documented.

Non-goals (for now): full Redis compatibility, clustering, Lua scripting, pub/sub, ACLs, TLS.

## 2. Guiding principles

1. Understand before abstracting. Write the mechanism explicitly first. Add interfaces only when they clarify a responsibility or help testing.
2. Every milestone is runnable and tested before the next starts.
3. Core has zero third-party dependencies. JUnit 5 is used for tests.
4. Record every significant decision in [design-decisions.md](design-decisions.md).
5. Make no claim (compatibility, durability, performance) that a test or measurement does not back.

## 3. Architecture

### 3.1 Layers

Dependencies point inward. The protocol layer knows nothing about storage. The store knows nothing about the network.

| Layer | Responsibility |
|---|---|
| `net` | Accept sockets, read and write bytes, manage connection lifecycle |
| `protocol` | Incremental RESP decoder and encoder (bytes to `RespValue` and back) |
| `command` | `CommandHandler` interface, registry, arity and argument validation, one class per command |
| `store` | `Database`, typed values, expiry index |
| `persist` | AOF writer and replayer |
| `server` | Configuration, wiring, startup, graceful shutdown |

### 3.2 Request flow

```
bytes -> net -> protocol.decode -> command.parse/validate -> dispatch
      -> execute against store -> (append to AOF if mutation) -> protocol.encode -> bytes
```

### 3.3 Key design choices

| Area | Choice | Reason |
|---|---|---|
| Concurrency | Phase 1: thread-per-client (virtual threads) with all commands run through a single serialized executor. Phase 2 (M7): NIO `Selector` event loop as a swap-in. Benchmark both. | Phase 1 is simple and keeps the focus on protocol and data. A single command executor makes commands atomic without per-key locks. Phase 2 gives a real comparison. |
| RESP decoding | Incremental. Operates on a buffer and returns "complete frame" or "need more bytes". | Correct under TCP fragmentation. Works with both concurrency models. |
| Keys and values | `byte[]` wrapped in a `Bytes` class with `equals` and `hashCode`. | Redis is binary-safe. Avoids charset bugs. |
| Typed values | Sealed interface `RedisValue` permitting `StringValue`, `ListValue`, `HashValue`, `SetValue`. | Pattern matching gives clean `WRONGTYPE` handling. |
| Command dispatch | `Map<String, CommandHandler>` registry with arity metadata. No reflection or annotation magic. | Easy to read and debug. |
| Expiry | Lazy check on access plus periodic active sweep that samples keys. Time comes from an injected `Clock`. | Mirrors Redis. Tests avoid `sleep`. |
| AOF | Append the RESP form of each successful mutation. Replay through the normal dispatcher on startup. `fsync` policy: `always`, `everysec`, `no`. Relative TTLs are logged as absolute timestamps. | Replay reuses existing code. Absolute timestamps make `EXPIRE` replay correctly. |
| Dependencies | None in core. | Keeps the learning focus. |

### 3.4 Package layout

Base package is a placeholder until chosen: `dev.memforge`.

```
src/main/java/dev/memforge/
  net/        server socket, connection handling
  protocol/   RespValue, RespDecoder, RespEncoder
  command/    CommandHandler, CommandRegistry, commands
  store/      Database, RedisValue types, Bytes, expiry
  persist/    AofWriter, AofReplayer
  server/     MemForgeServer, Config, Main
src/test/java/dev/memforge/   mirrors main
docs/
```

## 4. Milestones

Each milestone ends with passing tests and an updated `progress.md`.

### M1. TCP server foundations
- Maven project (Java 21), `.gitignore`, JUnit 5.
- Server that listens on a port, accepts clients, echoes bytes.
- Clean disconnect handling and resource cleanup.
- Done when: `nc localhost <port>` echoes input, multiple clients work, and an integration test covers connect, echo, disconnect.

### M2. RESP protocol
- `RespValue` types: simple string, error, integer, bulk string, array, null.
- Incremental decoder and encoder.
- Handles partial frames, pipelined requests, and malformed input.
- Done when: unit tests cover valid, partial, pipelined, and malformed input. `PING` and `ECHO` work from `redis-cli`.

### M3. Command pipeline
- `CommandHandler`, registry, arity checks, uniform error replies.
- Commands: `PING`, `ECHO`, `COMMAND` (minimal, so `redis-cli` is happy), `QUIT`.
- Done when: unknown command, wrong arity, and bad arguments return Redis-style errors.

### M4. Storage engine and strings
- `Database`, `Bytes`, `StringValue`.
- Commands: `SET` (with `NX`, `XX`), `GET`, `DEL`, `EXISTS`, `INCR`, `DECR`, `APPEND`, `STRLEN`, `KEYS` (simple glob), `DBSIZE`, `FLUSHALL`.
- Done when: behavior tests pass, including `WRONGTYPE` and integer overflow errors.

### M5. More data types
- Lists: `LPUSH`, `RPUSH`, `LPOP`, `RPOP`, `LLEN`, `LRANGE`.
- Hashes: `HSET`, `HGET`, `HDEL`, `HGETALL`, `HLEN`, `HEXISTS`.
- Sets: `SADD`, `SREM`, `SISMEMBER`, `SMEMBERS`, `SCARD`.
- Done when: each command has tests including empty-collection cleanup (a key disappears when its collection becomes empty).

### M6. TTL and expiration
- `EXPIRE`, `PEXPIRE`, `TTL`, `PTTL`, `PERSIST`, `SET ... EX/PX`.
- Lazy expiry on access, active sweeper thread or task.
- Injected `Clock`.
- Done when: deterministic tests with a fake clock cover expiry, and a sweeper test confirms unread keys are removed.

### M7. Concurrency
- Formalize the single serialized command executor.
- Add NIO event-loop server as an alternative to thread-per-client.
- Stress tests with many concurrent clients.
- Done when: both modes pass the same integration suite, and a short comparison is written into `design-decisions.md`.

### M8. AOF persistence
- AOF record format, writer, `fsync` policies.
- Done when: mutations are logged, and a test inspects the log contents.

### M9. Recovery and snapshot exploration
- Replay AOF on startup, tolerate a truncated final record.
- Explore a snapshot (RDB-like) format and AOF rewrite.
- Done when: a kill-and-restart test restores the data.

### M10. Transactions (exploration)
- `MULTI`, `EXEC`, `DISCARD`. Atomicity follows from the serialized executor.

### M11. Replication (exploration)
- Basic leader-to-follower command streaming. Only after M1 to M9 are stable.

### M12. Benchmarking and profiling
- Repeatable workloads: throughput, average, P95, P99 latency, memory, concurrent clients.
- Record hardware, OS, JVM version and flags, dataset size, client count.
- Compare with Redis only under equivalent, documented conditions.

## 5. Testing strategy

| Category | Scope |
|---|---|
| Unit | RESP codec, command logic, data structures, expiry with fake clock |
| Integration | Real socket client against a running server on an ephemeral port |
| Protocol | Valid, partial, pipelined, malformed frames |
| Concurrency | Many clients, shared keys, shutdown during load |
| Persistence | Log contents, restart recovery, truncated log |
| Interop | `redis-cli` smoke checks and, optionally, a client library in tests only |

## 6. Documentation plan

| File | Purpose | When written |
|---|---|---|
| `docs/plan.md` | This plan | Now |
| `docs/progress.md` | What is being built and what is next | Now, updated continuously |
| `docs/design-decisions.md` | ADRs with alternatives and trade-offs | Now (first ADRs), then per decision |
| `docs/architecture.md` | Architecture of what exists | After M3, grown per milestone |
| `docs/execution-flows.md` | Request, persistence, recovery flows | As flows are implemented |
| `docs/design-patterns.md` | Patterns actually used | As they appear |
| `docs/challenges-and-solutions.md` | Real problems met and how they were solved | As they happen |
| `docs/benchmarks/` | Benchmark configs and results | M12 |

## 7. Open items

- Base package name (placeholder `dev.memforge`).
- Default server port (proposal: 6380, to avoid clashing with a local Redis on 6379).
- Whether to include a Redis client library as a test-only dependency.
- Level of learning notes per step (minimal or detailed).
