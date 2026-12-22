# MemForge Progress

Living document. Updated at the end of each working step. It records what we are making now, what is done, and what comes next. The full plan is in [plan.md](plan.md).

Last updated: 2026-12-21

## What we are making

MemForge: a Redis-compatible in-memory database server in Java 21, built milestone by milestone for learning. See [plan.md](plan.md) section 1.

## Current status

Phase: M1 complete. M2 is next.

| Milestone | Scope | Status |
|---|---|---|
| Planning | Architecture, decisions, plan | Done |
| M1 | TCP server foundations | Done |
| M2 | RESP protocol | Next |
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

## How to build and run

Maven is installed locally at `~/tools/apache-maven-3.9.9/bin/mvn` (not on PATH).

```bash
~/tools/apache-maven-3.9.9/bin/mvn test            # build and run tests
java -cp target/classes dev.memforge.server.Main   # run on port 6380
echo hello | nc -q1 localhost 6380                 # try it
```

## Next up: M2, RESP protocol

Steps:
1. Learn the RESP format: simple strings (`+`), errors (`-`), integers (`:`), bulk strings (`$`), arrays (`*`), `\r\n` terminators.
2. Define `RespValue` (sealed interface with one record per type).
3. Write `RespEncoder`.
4. Write the incremental `RespDecoder`: returns a complete value or "need more bytes", and never consumes partial frames.
5. Unit tests: valid frames, frames split at every byte position, pipelined frames, malformed input.
6. Connect the decoder and encoder to `TcpServer` so `PING` and `ECHO` work from `redis-cli`.

Exit criteria: see [plan.md](plan.md) M2.

## Decisions

Confirmed by the user on 2026-12-21: base package `dev.memforge`, default port 6380, concurrency plan (ADR-001). Still open: test-only Redis client library, and depth of learning notes. The ADRs in `design-decisions.md` are still marked Proposed and will move to Accepted as each one is implemented.

## Log

| Date | Entry |
|---|---|
| 2026-12-21 | Architecture discussed. Plan and progress documents created. |
| 2026-12-21 | M1 implemented. A shutdown race (accept thread submitting to a closed executor) was found by a test run and fixed by joining the accept thread before closing clients and the executor. |
