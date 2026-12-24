# MemForge Progress

Living document. Updated at the end of each working step. It records what we are making now, what is done, and what comes next. The full plan is in [plan.md](plan.md).

Last updated: 2026-12-21

## What we are making

MemForge: a Redis-compatible in-memory database server in Java 21, built milestone by milestone for learning. See [plan.md](plan.md) section 1.

## Current status

Phase: M1 to M8 complete. M9 is next.

| Milestone | Scope | Status |
|---|---|---|
| Planning | Architecture, decisions, plan | Done |
| M1 | TCP server foundations | Done |
| M2 | RESP protocol | Done |
| M3 | Command pipeline | Done |
| M4 | Storage engine and strings | Done |
| M5 | Lists, hashes, sets | Done |
| M6 | TTL and expiration | Done |
| M7 | Concurrency (event loop) | Done |
| M8 | AOF persistence | Done |
| M9 | Recovery and snapshots | Next |
| M10 | Transactions | Planned |
| M11 | Replication | Planned |
| M12 | Benchmarking | Planned |

## Completion

Weighted by expected effort, not by milestone count. The weights are my estimate and can be adjusted. A milestone counts only when it is finished and tested. Partial work counts as 0 until then.

| Milestone | Weight | Done |
|---|---|---|
| M1 TCP server | 4 | 4 |
| M2 RESP protocol | 8 | 8 |
| M3 Command pipeline | 5 | 5 |
| M4 Storage and strings | 10 | 10 |
| M5 Lists, hashes, sets | 10 | 10 |
| M6 TTL and expiration | 7 | 7 |
| M7 Concurrency (event loop) | 12 | 12 |
| M8 AOF persistence | 9 | 9 |
| M9 Recovery and snapshots | 9 | 0 |
| M10 Transactions | 6 | 0 |
| M11 Replication | 9 | 0 |
| M12 Benchmarking | 11 | 0 |
| **Total** | **100** | **65** |

Overall: **65%** (M1 to M8 done; M8 is committed in the commit that follows this edit).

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
  - (Design changed in M5, see below: commands now read values through a typed `Database.get(key, Type.class)` instead of switching over `RedisValue`.)
  - `INCR`/`DECR` accept only canonical 64-bit integers (no `+5`, `007`, `-0`, spaces) and report overflow. `APPEND` refuses results over 512 MB.
  - Verification: 152 tests pass, repeated 3 times. Mutation check: with the executor bypassed, 20 clients doing 100 `INCR` each ended at 1237 instead of 2000 and 5 tests failed, so the tests do detect lost updates. `nc` check over the network matched expectations.

- M5:
  - `store/`: `ListValue` (`ArrayDeque`, Redis index rules in `range`), `HashValue` (`LinkedHashMap`), `SetValue` (`LinkedHashSet`), `WrongTypeException`. `RedisValue` now permits four types.
  - `Database.get(key, Type.class)`: returns the value, null if missing, or throws `WrongTypeException`. `CommandDispatcher` turns that into `WRONGTYPE ...`. A key holding any other type is rejected by default, including types added later. This replaced the plan to switch exhaustively in every command. The exhaustive switch remains in `TYPE`, which must name every type.
  - Commands: `LPUSH`, `RPUSH`, `LPOP`/`RPOP` (with optional count), `LLEN`, `LRANGE`, `HSET` (multiple pairs), `HGET`, `HDEL`, `HGETALL` (flat array, insertion order), `HLEN`, `HEXISTS`, `SADD`, `SREM`, `SISMEMBER`, `SMEMBERS`, `SCARD`, `TYPE`.
  - Grouped as `ListCommands`, `HashCommands`, `SetCommands` using a small `SimpleCommand` (name, arity, method). Earlier commands remain one class each.
  - A collection that becomes empty deletes its key. Existing commands (`GET`, `INCR`, `APPEND`, `STRLEN`) now reject collections with `WRONGTYPE`. `SET` still overwrites any type.
  - Verification: 200 tests pass, repeated 3 times. `WrongTypeTest` runs all 22 typed commands against the 3 wrong types (66 cases) and checks that no state changed. Mutation check: removing the empty-list cleanup made 2 tests fail. `nc` check over the network matched expectations.

- M6:
  - `Database(Clock)`: a deadline per key, plus a second index sorted by deadline (`TreeMap` from deadline to keys). A key is dead when `now >= deadline`. Every accessor deletes a due key first (lazy expiry). `size()` and `keys()` delete all due keys first, so `DBSIZE`, `KEYS` and `EXISTS` never include dead keys (option A). `removeExpired(limit)` finds due keys in time proportional to the number found.
  - `put` keeps the deadline of a live key (so `INCR`, `APPEND` and collection writes keep their TTL). `SET` clears it. `remove` and `FLUSHALL` always clear it. A key recreated after its collection emptied has no TTL.
  - `CommandExecutor.execute(Runnable)`: queues an internal task on the command thread. A failing task is logged and does not stop the thread.
  - `server/ExpirySweeper`: a timer queues a batch every 100 ms (1000 keys per batch). A full batch queues another one behind waiting client requests, so a large backlog cannot starve clients. `Main` starts it and closes it before the executor.
  - Commands: `EXPIRE`, `PEXPIRE`, `TTL`, `PTTL` (seconds rounded to nearest, as in Redis), `PERSIST`, `SET ... EX|PX` (combinable with `NX`/`XX`). A time of zero or less on `EXPIRE` deletes the key. Overflow and non-positive `SET` times give `invalid expire time`. Everything is validated before anything changes.
  - Verification: 255 tests pass, repeated 3 times, using a fake clock. Mutation checks: skipping the purge in `size()` failed 3 tests, keeping a replaced deadline in the time index failed 1, and a do-nothing sweeper failed 4. A real-time check against the running server showed a 2 s key expiring and a TTL surviving `INCR`.

- M7:
  - `net/Server` interface (`start`, `port`, `close`), implemented by `TcpServer` (blocking, one virtual thread per client, commands on `CommandExecutor`) and the new `NioServer`.
  - `NioServer`: one `memforge-event-loop` thread runs a `Selector` loop and everything else: accept, read, decode, execute the dispatcher inline (design option A), encode, write. It is the only thread that touches the `Database`, so it needs no `CommandExecutor`.
  - Per connection: an input buffer (8 KB, grows to 64 MB, shrinks when idle), a `ClientSession`, and a queue of unsent replies. Partial writes keep the rest queued and wait for write-readiness. Backpressure: reading from a client stops while 1 MB or more of its replies is unsent, and resumes when it catches up. A client that half-closes still gets its pending replies. `QUIT` and protocol errors close after the replies are sent.
  - `NioServer.execute(Runnable)` (it implements `Executor`) queues a task on the loop thread and wakes the selector. `CommandExecutor` implements `Executor` too, and `ExpirySweeper` now takes any `Executor`, so active expiry works in both modes.
  - `Main [port] [blocking|nio]` picks the mode. Default is `blocking`. An unknown mode exits with code 2.
  - `TCP_NODELAY` is now set on client sockets in both servers, so a comparison is fair and small replies are not delayed.
  - Tests: the old integration suite became an abstract `ServerIntegrationTest` (29 tests) run by `BlockingServerIntegrationTest` and `NioServerIntegrationTest`, so both servers must behave identically. `NioServerTest` (11 tests) covers the loop thread, the task queue, sweeper on the loop thread, a 16 MB reply, a client that never reads (others stay responsive, nothing lost, backpressure engages), half-close with pending replies, `close()` with a stuck client, and 300 connections. 296 tests pass, repeated 3 times.
  - Mutation checks: dropping the unsent part of a partial write failed 3 tests, closing at EOF with replies pending failed 1, and removing backpressure initially passed. That exposed a weak assertion (it checked after 500 ms, too early). It now waits up to 2 s for the sender to finish, and the mutation fails the test.
  - Manual `nc` check: both modes returned identical replies for `SET`, `GET`, `EXPIRE`, `QUIT`, with the key expiring after 1 s.

- M8:
  - `Command.isWrite()` (default false). Eighteen commands are write commands. After a write command succeeds, `CommandDispatcher` appends it to a `WriteLog`. Reads, failed commands and `WRONGTYPE` replies are never logged. A command that changed nothing (for example `DEL` of a missing key) is still logged as received, which replays harmlessly. `SET` and `EXPIRE` are exceptions: they log nothing when they changed nothing.
  - Time-relative commands are logged as absolute: `EXPIRE`/`PEXPIRE` become `PEXPIREAT key <deadline>` (or `DEL key` when the time is zero or less), and `SET k v [NX|XX] EX|PX n` becomes `SET k v` plus `PEXPIREAT`. Commands do this through `ClientSession.propagateAs(...)` and `propagateNothing()`. New command: `PEXPIREAT key unix-ms` (a time in the past deletes the key).
  - `persist/AofWriter` (implements `WriteLog`): appends RESP-encoded commands to a file, repeats partial writes, supports `FsyncPolicy` `ALWAYS` (force before the reply), `EVERYSEC` (background thread, only when there were new writes) and `NO` (force only on close). One append call is one unit, so `SET` plus its `PEXPIREAT` stay together.
  - Failure is sticky: after one failed write or sync, the writer refuses everything until restart (a half-written record must not be followed by more). While the log is failed, the dispatcher refuses write commands with `MISCONF ... write commands are disabled` before they run, and reads keep working. If the write fails after a command ran, the reply is `MISCONF ... applied in memory but not saved`.
  - `ServerOptions` and `Main`: `[port] [blocking|nio] [--aof <file>] [--appendfsync always|everysec|no]`. Persistence is off by default. `Main` refuses to start on a non-empty log file until M9 can load it. A clean shutdown (SIGTERM, Ctrl+C) closes the log after the servers stop, so every executed command is in it.
  - Safety net tests: `WriteClassificationTest` forces every command to be classified read or write, checks that read-only commands change nothing and write commands change something. `AofReplayEquivalenceTest` replays a logged script into an empty database at a later time and compares data and absolute deadlines.
  - Verification: 349 tests pass. Mutation checks (each caught): a write command not marked as a write (2 failures), `SET ... EX` logged with the relative option (7), failed commands logged (2), writes accepted while the log is failed (4), `ALWAYS` not forcing (2). Manual check through `Main` in both modes produced identical files with no relative times.

## How to build and run

Maven is installed locally at `~/tools/apache-maven-3.9.9/bin/mvn` (not on PATH).

```bash
~/tools/apache-maven-3.9.9/bin/mvn test            # build and run tests
java -cp target/classes dev.memforge.server.Main   # run on port 6380, blocking mode
java -cp target/classes dev.memforge.server.Main 6380 nio   # event-loop mode
java -cp target/classes dev.memforge.server.Main 6380 nio --aof data.aof --appendfsync everysec   # with persistence (new file only, until M9)
echo hello | nc -q1 localhost 6380                 # try it
```

## Next up: M9, recovery and snapshot exploration

Goal: start from an existing AOF and get the same data back. Then explore a snapshot format and log rewrite.

Steps:
1. `AofLoader`: read the file with `RespDecoder`, execute each command through the normal dispatcher with logging off, then remove the "refuse non-empty file" check in `Main`.
2. Truncated tail: a crash can leave half a record at the end. Detect it (the decoder returns "incomplete"), load everything before it, truncate the file to the last complete record, and say so. A malformed record in the middle is a different case: stop with an error and do not guess.
3. **Loading must not apply expiry** (found while designing M8). Replay runs later than the original commands. A key whose deadline has passed would be deleted by the first command that touches it, and a later `INCR` in the log would then recreate it without a TTL, so it would never expire. `Database` needs a loading mode in which keys are not expired, and `PEXPIREAT` with a time in the past must set the deadline instead of deleting. After loading, expiry is switched on and the sweeper removes what is due.
4. Tests: round trip (run, stop, load, compare), truncated tail at every byte position of the last record, a corrupt middle record, expiry across a restart with a fake clock (including the `INCR`-after-deadline case above), and loading a large file.
5. Snapshot exploration: write the whole database in a compact binary or RESP-based format, load it, and measure size and load time against replaying the AOF. Decide whether a snapshot plus the AOF tail is worth building.
6. AOF rewrite exploration: replace a long log by the shortest command list that reproduces the current data. Decide how it runs without blocking clients (the database is owned by one thread).

Open questions for M9: whether snapshot and rewrite are built or only written up (the plan says "exploration"), and what the server does when the log is damaged in the middle.

Known limitations carried forward: `KEYS` blocks all clients while it scans, `APPEND` copies the whole string each time, `COMMAND` returns an empty array, inline commands are rejected, `redis-cli` is not installed here, and the 64 MB per-connection request cap has no test. Both servers listen on all network interfaces and have no authentication. The AOF failure state is sticky until restart, and writes are not batched (one `write` call per write command).

Exit criteria: see [plan.md](plan.md) M9.

## Decisions

Confirmed by the user on 2026-12-21: base package `dev.memforge`, default port 6380, concurrency plan (ADR-001), and (at M4) building the single command executor now instead of a temporary lock. Still open: test-only Redis client library, and depth of learning notes. ADR-001 to ADR-008 are all Accepted. Loading and rewrite (the remaining parts of ADR-006) are M9.

## Log

| Date | Entry |
|---|---|
| 2026-12-21 | Architecture discussed. Plan and progress documents created. |
| 2026-12-21 | M8 finished: AOF writer, fsync policies, absolute-time logging, failure handling. 349 tests pass. |
| 2026-12-21 | M7 finished: NIO event-loop server, shared integration suite for both servers. 296 tests pass. |
| 2026-12-21 | M6 finished: TTL commands, lazy and active expiry, exact DBSIZE/KEYS. 255 tests pass. |
| 2026-12-21 | M5 finished: lists, hashes, sets, TYPE, typed lookup with WRONGTYPE. 200 tests pass. |
| 2026-12-21 | M4 finished: storage, 11 commands, single command executor. 152 tests pass. |
| 2026-12-21 | M3 finished: dispatcher, registry, sessions, QUIT. 98 tests pass. |
| 2026-12-21 | M2 finished: codec wired into `TcpServer`, 78 tests pass. |
| 2026-12-21 | M2 codec implemented with 50 tests. |
| 2026-12-21 | M1 implemented. A shutdown race (accept thread submitting to a closed executor) was found by a test run and fixed by joining the accept thread before closing clients and the executor. |
