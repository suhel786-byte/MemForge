# MemForge Progress

Living document. Updated at the end of each working step. It records what we are making now, what is done, and what comes next. The full plan is in [plan.md](plan.md).

Last updated: 2026-12-21

## What we are making

MemForge: a Redis-compatible in-memory database server in Java 21, built milestone by milestone for learning. See [plan.md](plan.md) section 1.

## Current status

Phase: M1 complete. M2 in progress (codec done, server wiring remaining).

| Milestone | Scope | Status |
|---|---|---|
| Planning | Architecture, decisions, plan | Done |
| M1 | TCP server foundations | Done |
| M2 | RESP protocol | In progress |
| M3 | Command pipeline | Planned |
| M4 | Storage engine and strings | Planned |
| M5 | Lists, hashes, sets | Planned |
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

## How to build and run

Maven is installed locally at `~/tools/apache-maven-3.9.9/bin/mvn` (not on PATH).

```bash
~/tools/apache-maven-3.9.9/bin/mvn test            # build and run tests
java -cp target/classes dev.memforge.server.Main   # run on port 6380
echo hello | nc -q1 localhost 6380                 # try it
```

## Next up: finish M2, connect the codec to the server

Steps:
1. Change `TcpServer.handleClient` to keep a read buffer, call `RespDecoder.decode` in a loop (handling `null` as "read more" and compacting the buffer), and write replies with `RespEncoder`.
2. Reply to `PING` with `+PONG` and to `ECHO x` with the bulk string. Anything else gets an error. This is a temporary stand-in for the M3 command pipeline.
3. On `RespProtocolException`, send an error reply and close the connection.
4. Integration tests over a real socket, including a command split across two writes and two pipelined commands.
5. Manual check with `redis-cli` (not installed yet) or `nc`.

Known limitation: inline commands (plain `PING\r\n` typed into telnet) are rejected. Real Redis accepts them.

Exit criteria: see [plan.md](plan.md) M2.

## Decisions

Confirmed by the user on 2026-12-21: base package `dev.memforge`, default port 6380, concurrency plan (ADR-001). Still open: test-only Redis client library, and depth of learning notes. The ADRs in `design-decisions.md` are still marked Proposed and will move to Accepted as each one is implemented.

## Log

| Date | Entry |
|---|---|
| 2026-12-21 | Architecture discussed. Plan and progress documents created. |
| 2026-12-21 | M2 codec implemented with 50 tests. Server wiring still to do. |
| 2026-12-21 | M1 implemented. A shutdown race (accept thread submitting to a closed executor) was found by a test run and fixed by joining the accept thread before closing clients and the executor. |
