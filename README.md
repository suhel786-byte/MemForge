# MemForge

<p align="center">
  <strong>A Redis-Compatible In-Memory Database Engine Built from Scratch in Java 21</strong>
</p>

<p align="center">
  Exploring database internals, networking, concurrency, data structures, and persistence through hands-on systems engineering.
</p>

---

> **Project status:** Initial development / architecture and learning roadmap  
> **Important:** MemForge is being built incrementally. The architecture and capabilities described as planned below are design goals, not claims that those features are already implemented.

## Table of Contents

- [Overview](#overview)
- [Why MemForge?](#why-memforge)
- [Project Goals](#project-goals)
- [Planned Architecture](#planned-architecture)
- [Request Lifecycle](#planned-request-lifecycle)
- [Technology Stack](#technology-stack)
- [Development Roadmap](#development-roadmap)
- [Engineering Principles](#engineering-principles)
- [Testing and Benchmarking](#testing-and-benchmarking)
- [Repository Structure](#planned-repository-structure)
- [Getting Started](#getting-started)
- [Documentation](#documentation)
- [Project Scope and Compatibility](#project-scope-and-compatibility)
- [Contributing](#contributing)
- [License](#license)

## Overview

**MemForge** is a learning-driven systems engineering project to build a Redis-compatible, in-memory key-value database from the ground up using **Java 21**.

Rather than relying on an existing database implementation, the project aims to progressively implement the core mechanisms that make an in-memory database work:

- TCP-based client-server communication.
- Redis Serialization Protocol (RESP) parsing and encoding.
- Command parsing, validation, and dispatch.
- In-memory key-value storage and data structures.
- Concurrent client handling and thread safety.
- Key expiration through TTL.
- Append-Only File (AOF) persistence and recovery.
- Benchmarking, profiling, and performance optimization.

The implementation will be developed milestone by milestone. Each component will be accompanied by tests and engineering notes explaining its design, trade-offs, and behavior.

## Why MemForge?

In-memory databases sit at the intersection of several important areas of computer science and software engineering. Building one provides a practical way to study how networking, protocol design, data structures, concurrency, and persistence fit together in a real server.

MemForge focuses on understanding those internals instead of hiding them behind a framework.

The project is intended to answer questions such as:

- How does a server accept and manage multiple TCP client connections?
- How are bytes on a network connection decoded into structured commands?
- How should commands be validated, dispatched, and executed?
- Which data structures make key lookup and updates efficient?
- How can multiple clients safely access shared state?
- How can in-memory state survive a process restart?
- What happens when a client disconnects or a persistence operation fails?
- How should throughput and tail latency be measured?

## Project Goals

1. Build a working TCP server using Java networking APIs.
2. Implement the subset of RESP required for supported Redis-compatible commands.
3. Design a modular command-processing pipeline.
4. Implement an in-memory storage engine and progressively add data types.
5. Explore concurrency models and safe shared-state access.
6. Add TTL-based expiration.
7. Implement persistence and restart recovery.
8. Validate behavior through automated tests and failure scenarios.
9. Measure performance with reproducible benchmarks.
10. Document architectural decisions and trade-offs throughout development.

## Planned Architecture

The following is a **conceptual target architecture**. Components will be added or revised as the implementation evolves. It is not a diagram of already completed code.

```mermaid
flowchart TD
    C["Redis-compatible Client"] --> N["TCP Connection Layer"]
    N --> S["Socket Server"]
    S --> P["RESP Decoder / Encoder"]
    P --> CP["Command Parser and Validator"]
    CP --> D["Command Dispatcher"]
    D --> E["Command Execution"]
    E --> ST["In-Memory Storage Engine"]
    ST --> DS["Data Structures"]
    ST --> TTL["TTL / Expiration"]
    E -. "durable mutations, if enabled" .-> AOF["AOF Persistence"]
    AOF --> REC["Recovery on Startup"]
    REC --> ST
```

### Planned component responsibilities

| Component | Intended responsibility |
|---|---|
| TCP connection layer | Accept client connections and manage connection lifecycle. |
| RESP decoder / encoder | Convert between network bytes and supported RESP values. |
| Command parser | Parse command name and arguments and validate request structure. |
| Command dispatcher | Route a validated command to its implementation. |
| Command execution | Apply command semantics and produce a result. |
| Storage engine | Provide key lookup, insertion, update, and deletion. |
| Data structures | Store supported value types and implement their operations. |
| TTL / expiration | Track expiration metadata and remove expired keys. |
| AOF persistence | Record mutations for later reconstruction, once implemented. |
| Recovery | Rebuild state from persisted data during startup, once implemented. |

## Planned Request Lifecycle

A typical command is expected to travel through the following pipeline:

```mermaid
sequenceDiagram
    participant Client
    participant TCP as TCP Server
    participant RESP as RESP Codec
    participant Parser as Command Parser
    participant Dispatcher
    participant Engine as Command Engine
    participant Store as Storage Engine

    Client->>TCP: Send request bytes
    TCP->>RESP: Received byte stream
    RESP->>RESP: Decode RESP frame
    RESP-->>Parser: Structured request
    Parser->>Parser: Validate command and arguments
    Parser-->>Dispatcher: Parsed command
    Dispatcher->>Engine: Execute command
    Engine->>Store: Read or mutate data
    Store-->>Engine: Result
    Engine-->>RESP: Response value
    RESP-->>TCP: Encoded RESP response
    TCP-->>Client: Send response bytes
```

This sequence describes the intended flow. Actual framing, connection handling, error paths, and persistence ordering will be documented after those behaviors are implemented and tested.

## Technology Stack

| Technology | Intended use |
|---|---|
| Java 21 | Primary implementation language |
| Maven | Build and dependency management |
| Java networking APIs | TCP sockets and client-server communication |
| JUnit 5 | Automated testing |
| Git and GitHub | Version control and project collaboration |
| Mermaid | Architecture and flow diagrams in documentation |

The database core will favor Java's standard library where practical. Additional dependencies will be introduced only when they provide a clear benefit.

## Development Roadmap

The project will be developed in the following milestones. A milestone is complete only when its implementation and relevant tests are in place.

| Milestone | Scope | Status |
|---|---|---|
| M1 | Networking fundamentals and TCP server | Planned |
| M2 | RESP protocol decoding and encoding | Planned |
| M3 | Command parsing and dispatch | Planned |
| M4 | In-memory key-value storage engine | Planned |
| M5 | Data structures: Strings, Lists, Hashes, Sets | Planned |
| M6 | TTL and key expiration | Planned |
| M7 | Concurrent client handling and synchronization | Planned |
| M8 | Append-Only File persistence | Planned |
| M9 | Startup recovery and snapshotting exploration | Planned |
| M10 | Transaction support and atomicity exploration | Planned |
| M11 | Replication exploration | Planned |
| M12 | Benchmarking, profiling, and optimization | Planned |

### Milestone details

#### M1 — Networking fundamentals and TCP server

- Understand TCP, UDP, IP addresses, ports, and sockets.
- Learn the client-server connection lifecycle.
- Build a basic Java TCP server.
- Accept client connections and exchange messages.
- Handle disconnects and resource cleanup.

#### M2 — RESP protocol

- Understand RESP framing and supported data types.
- Implement decoding of incoming requests.
- Implement encoding of server responses.
- Handle incomplete, malformed, and invalid requests.

#### M3 — Command processing engine

- Parse command names and arguments.
- Validate command arity and argument types.
- Dispatch commands to focused implementations.
- Standardize success and error responses.

#### M4–M5 — Storage engine and data structures

- Implement key-value storage.
- Add supported value types incrementally.
- Define operation semantics and complexity.
- Test edge cases and storage behavior.

#### M6–M7 — Expiration and concurrency

- Track key expiration metadata.
- Explore lazy and active expiration strategies.
- Select and document a client-handling concurrency model.
- Protect shared state and test race conditions.

#### M8–M9 — Persistence and recovery

- Explore AOF record format and write ordering.
- Implement persistence for supported mutations.
- Define durability behavior and failure handling.
- Recover state during startup.
- Evaluate snapshotting as a complementary mechanism.

#### M10–M11 — Advanced database capabilities

- Explore transaction semantics and atomic execution.
- Study replication models and consistency trade-offs.
- Implement only after the foundational server is stable.

#### M12 — Performance engineering

- Establish repeatable benchmark workloads.
- Measure throughput and average, P95, and P99 latency.
- Measure memory usage and concurrent-client behavior.
- Profile bottlenecks and document optimizations.
- Compare with Redis only under equivalent, documented conditions.

## Engineering Principles

### Understand before abstracting

Implement core mechanisms explicitly before introducing abstractions. Use interfaces and patterns when they clarify responsibilities or make behavior easier to test—not merely to increase architectural complexity.

### Test behavior, including failure behavior

Testing should cover normal operations, invalid inputs, protocol edge cases, client disconnects, concurrent access, persistence failures, and recovery as those capabilities are introduced.

### Record architectural decisions

Important choices should be captured in `docs/design-decisions.md`, including:

- The problem being addressed.
- The selected approach.
- Alternatives considered.
- Benefits and trade-offs.
- Consequences and follow-up work.

### Measure instead of guessing

Performance claims must be supported by reproducible measurements. Record the hardware, operating system, JVM version and flags, workload, client count, dataset size, and benchmark configuration alongside results.

## Testing and Benchmarking

Testing and benchmarking will evolve with the implementation.

Planned test categories:

- Unit tests for protocol parsing, command behavior, and data structures.
- Integration tests for client-server communication.
- Protocol tests for valid, malformed, and incomplete requests.
- Concurrency tests for shared-state access and multiple clients.
- Persistence tests for write behavior and restart recovery.
- Failure tests for disconnects, shutdown, and interrupted operations.

No performance figures are published in this initial document. Benchmark results will be added only after they have been measured and can be reproduced.

## Planned Repository Structure

The repository will evolve toward a structure similar to the following. Names may change as the implementation takes shape.

```text
MemForge/
├── src/
│   ├── main/
│   │   └── java/
│   │       └── .../
│   └── test/
│       └── java/
│           └── .../
├── docs/
│   ├── architecture.md
│   ├── design-decisions.md
│   ├── execution-flows.md
│   ├── design-patterns.md
│   ├── challenges-and-solutions.md
│   └── benchmarks/
├── pom.xml
├── README.md
└── .gitignore
```

## Getting Started

MemForge is at its initial development stage. Setup and execution instructions will be added once the first runnable server milestone is implemented.

### Prerequisites

- JDK 21
- Maven (or Maven Wrapper, once configured)
- Git

### Clone the repository

```bash
git clone <your-memforge-repository-url>
cd MemForge
```

### Build and run

Build and run commands will be documented after the Maven project and initial server entry point are committed.

## Documentation

Engineering documentation will live in the `docs/` directory.

| Document | Purpose |
|---|---|
| `architecture.md` | System architecture and component responsibilities |
| `design-decisions.md` | Architecture Decision Records and trade-offs |
| `execution-flows.md` | Request, command, persistence, and recovery flows |
| `design-patterns.md` | Patterns actually used and why |
| `challenges-and-solutions.md` | Real implementation problems and their solutions |
| `benchmarks/` | Reproducible performance configurations and results |

## Project Scope and Compatibility

MemForge aims to support a documented subset of the Redis protocol and command behavior. Compatibility will be established incrementally through protocol and client interoperability tests.

The project will not claim full Redis compatibility unless that level of compatibility has been demonstrated.

Likewise, persistence guarantees, concurrency safety, transaction semantics, and performance characteristics will be described only to the extent supported by implementation and tests.

## Contributing

This project follows a milestone-based development workflow.

1. Discuss or document the problem before making a significant architectural change.
2. Keep changes focused and modular.
3. Add or update tests for behavior changes.
4. Update engineering documentation when architecture or behavior changes.
5. Use clear, descriptive Git commits.

## License

No license has been selected yet. Until a license is added to the repository, all rights remain with the copyright holder and reuse should not be assumed.

---

<p align="center">
  <strong>MemForge — Learn the internals. Build the engine. Measure the result.</strong>
</p>
