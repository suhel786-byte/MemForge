# MemForge Progress

Living document. Updated at the end of each working step. It records what we are making now, what is done, and what comes next. The full plan is in [plan.md](plan.md).

Last updated: 2026-12-21

## What we are making

MemForge: a Redis-compatible in-memory database server in Java 21, built milestone by milestone for learning. See [plan.md](plan.md) section 1.

## Current status

Phase: M1 to M4 complete. M5 is next.

| Milestone | Scope | Status |
|---|---|---|
| Planning | Architecture, decisions, plan | Done |
| M1 | TCP server foundations | Done |
| M2 | RESP protocol | Done |
| M3 | Command pipeline | Done |
| M4 | Storage engine and strings | Done |
| M5 | Lists, hashes, sets | Next |
| M6 | TTL and expiration | Planned |
| M7 | Concurrency (event loop) | Planned |
| M8 | AOF persistence | Planned |
| M9 | Recovery and snapshots | Planned |
| M10 | Transactions | Planned |
| M11 | Replication | Planned |
| M12 | Benchmarking | Planned |

## Done

- README, `docs/plan.md`, `docs/progress.md`, `docs/design-decisions.md`.
- M1:
  - `pom.xml` (Java 21, JUnit 5.10.2) and `.gitignore`.
  - `net/TcpServer`: binds a port, accept loop on a platform thread, one virtual thread per client, echoes bytes, closes everything on shutdown.
  - `server/Main`: starts the server on port 6380 (or the port given as an argument).
  - `TcpServerTest`: 6 tests (echo, multiple messages, binary data, 50 concurrent clients, client disconnect, server shutdown). All pass, repeated 5 times.
  - Manual check with `nc` against `Main` echoed the input.

- M2 (codec part):
  - `protocol/RespValue`: sealed interface (SimpleString, ErrorMessage, IntegerValue, BulkString, ArrayValue, Null).
  - `protocol/RespEncoder`: value to bytes.
  - `protocol/RespDecoder`: incremental. Returns the value, or `null` for "need more bytes" with the buffer position restored. Throws `RespProtocolException` on bad input. Limits: line 64 KB, bulk 512 MB, array 1M elements, nesting 32.
  - `RespEncoderTest` (10) and `RespDecoderTest` (40): every frame cut at every byte position, pipelining, malformed input, limits, encode/decode round trip. 56 tests pass in total.

- M2 (server part):
  - `command/RequestHandler`: interface, one decoded request in, one reply out.
  - `command/PingEchoHandler`: temporary handler for `PING` and `ECHO`. Sanitizes client text in error replies so a client cannot inject protocol lines.
  - `net/TcpServer` now reads into a growable buffer (8 KB, doubling to a 64 MB cap, shrinking back when idle), decodes complete requests in a loop, and flushes all replies once per read. A protocol error gets an error reply and the connection is closed. A handler exception gets `-ERR internal error` and the connection stays open.
  - Tests: requests split across writes, sent one byte at a time, pipelined, pipelined plus partial, a 3 MB value, malformed input, replies delivered before a protocol error, handler exception, 50 concurrent clients. 78 tests pass in total, repeated 3 times.
  - Manual check with `nc` and raw RESP returned `+PONG`, a bulk echo, an unknown-command error, and a protocol error.

- M3:
  - `command/Command` (name, arity, execute), `CommandRegistry` (case-insensitive, rejects duplicates and arity 0), `CommandDispatcher` (shape check, lookup, arity check, execute), `CommandErrors` (all error wording, with sanitizing).
  - `ClientSession`: per-connection state, created by `TcpServer` for each connection. `QUIT` calls `session.requestClose()`, and the server sends the reply, ignores any requests pipelined after it, and closes. This is design option B from the M3 discussion, chosen because `MULTI/EXEC` in M10 needs per-connection state.
  - Commands: `PING`, `ECHO`, `COMMAND` (minimal: always an empty array), `QUIT`.
  - Arity follows the Redis convention: counts the command name, negative means "at least". `execute` receives the arguments without the name.
  - `PingEchoHandler` removed.
  - 98 tests pass, repeated 3 times. `nc` check: `PING, QUIT, PING` returned `+PONG`, `+OK`, then closed.

- M4:
  - `store/Bytes` (immutable, content equality, `wrap` vs `copyOf`), `RedisValue` (sealed), `StringValue`, `Database` (plain `HashMap`, single-thread use only), `GlobPattern` (`*`, `?`, `[a-z]`, `[^x]`, `\` escapes, no exponential backtracking).
  - `command/CommandExecutor`: runs every request on one `memforge-commands` thread. Wraps the dispatcher as a `RequestHandler`, so `TcpServer` did not change. `Main` wires `Database` to dispatcher to executor to server.
  - Commands: `SET` (`NX`, `XX`), `GET`, `DEL`, `EXISTS`, `INCR`, `DECR`, `APPEND`, `STRLEN`, `KEYS`, `DBSIZE`, `FLUSHALL [ASYNC|SYNC]`. Each takes the `Database` in its constructor.
  - Commands switch exhaustively over the sealed `RedisValue`. When M5 adds a type, the compiler lists every command that needs a `WRONGTYPE` decision.
  - `INCR`/`DECR` accept only canonical 64-bit integers (no `+5`, `007`, `-0`, spaces) and report overflow. `APPEND` refuses results over 512 MB.
  - Verification: 152 tests pass, repeated 3 times. Mutation check: with the executor bypassed, 20 clients doing 100 `INCR` each ended at 1237 instead of 2000 and 5 tests failed, so the tests do detect lost updates. `nc` check over the network matched expectations.

## How to build and run

Maven is installed locally at `~/tools/apache-maven-3.9.9/bin/mvn` (not on PATH).

```bash
~/tools/apache-maven-3.9.9/bin/mvn test            # build and run tests
java -cp target/classes dev.memforge.server.Main   # run on port 6380
echo hello | nc -q1 localhost 6380                 # try it
```

## Next up: M5, lists, hashes, sets

Steps:
1. Add `ListValue`, `HashValue`, `SetValue` to the sealed `RedisValue`. The compiler will then flag every existing command. Decide for each one (mostly `WRONGTYPE`).
2. Choose the backing structures (for example `ArrayDeque` or a linked structure for lists, `HashMap` for hashes, `HashSet` for sets) and note the complexity of each operation.
3. Add `WRONGTYPE` to `CommandErrors`.
4. Commands: `LPUSH`, `RPUSH`, `LPOP`, `RPOP`, `LLEN`, `LRANGE`, `HSET`, `HGET`, `HDEL`, `HGETALL`, `HLEN`, `HEXISTS`, `SADD`, `SREM`, `SISMEMBER`, `SMEMBERS`, `SCARD`.
5. Delete the key when a collection becomes empty (Redis behavior).
6. Add `TYPE`, which is small and makes the type visible to clients.
7. Tests: every command, `WRONGTYPE` across all type pairs, empty-collection cleanup, index edge cases for `LRANGE`.

Known limitations carried forward: `SET` does not accept `EX`/`PX` yet (M6), `KEYS` blocks all clients while it scans, `APPEND` copies the whole string each time, `COMMAND` returns an empty array, inline commands are rejected, and `redis-cli` is not installed here.

Exit criteria: see [plan.md](plan.md) M5.

## Decisions

Confirmed by the user on 2026-12-21: base package `dev.memforge`, default port 6380, concurrency plan (ADR-001), and (at M4) building the single command executor now instead of a temporary lock. Still open: test-only Redis client library, and depth of learning notes. ADR-001, 002, 003, 004 and 007 are Accepted (implemented and tested). ADR-005 (expiry) and ADR-006 (AOF) remain Proposed.

## Log

| Date | Entry |
|---|---|
| 2026-12-21 | Architecture discussed. Plan and progress documents created. |
| 2026-12-21 | M4 finished: storage, 11 commands, single command executor. 152 tests pass. |
| 2026-12-21 | M3 finished: dispatcher, registry, sessions, QUIT. 98 tests pass. |
| 2026-12-21 | M2 finished: codec wired into `TcpServer`, 78 tests pass. |
| 2026-12-21 | M2 codec implemented with 50 tests. |
| 2026-12-21 | M1 implemented. A shutdown race (accept thread submitting to a closed executor) was found by a test run and fixed by joining the accept thread before closing clients and the executor. |
