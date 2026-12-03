# Prompt-to-Predictable RTL

This repository investigates whether an AI coding agent can generate
functionally correct, synthesizable, time-predictable hardware from explicit
cycle-level timing contracts.

The implementation uses Chisel. The benchmark currently progresses through a
non-work-conserving TDMA arbiter, bounded FIFO, scheduled source network
interface, static-permutation router, destination-aware queued crossbar,
single-hop memory NoC, and a registered 4x4 XY mesh. The mesh connects 12
processor initiators to four synchronous corner memories. Offline-generated
TDM tables control every router output, permitting spatial concurrency while
avoiding run-time arbitration. The scheduler constructs all 48 round-trip
processor/memory circuits in a provably minimum 12-cycle frame. Each component
has an explicit functional and timing contract in [spec](spec/).

## Requirements

- JDK 17 or newer
- sbt
- Verilator

## Run the experiment

```sh
sbt test
```

Run the complete simulation, RTL emission, Verilator lint, generic Yosys
synthesis, and repository-hygiene workflow:

```sh
./scripts/evaluate-rtl.sh
```

Generate SystemVerilog for a four-client arbiter with two-cycle slots:

```sh
sbt "runMain predictable.EmitTdmaArbiter"
```

Generated RTL is written to `generated/` and is not tracked by Git.

Generate SystemVerilog for a four-entry, 32-bit FIFO:

```sh
sbt "runMain predictable.EmitPredictableFifo"
```

The remaining emitters are `predictable.EmitScheduledNetworkInterface`,
`predictable.EmitStaticPermutationRouter`, and
`predictable.EmitStaticQueuedCrossbar`. The integrated memory NoC emitter is
`predictable.EmitTimePredictableMemoryNoC`; the 4x4 mesh emitter is
`predictable.EmitTimePredictableMesh4x4`.

## Current validation

- Fixed-schedule behavior with all clients requesting
- Preservation of idle slots in the non-work-conserving schedule
- Differential checking against a cycle-level reference model
- 1,000 cycles of deterministic randomized request traffic
- Mutation test for a scheduler that skips the final client
- FIFO order checking across non-power-of-two pointer wraparound
- Explicit FIFO empty/full boundary timing checks
- 2,000 cycles of deterministic randomized FIFO traffic
- Mutation test for an early-wrapping FIFO write pointer
- Network-interface checking across idle and occupied schedule slots
- 2,500 cycles of randomized scheduled network-interface traffic
- Saturated network-interface latency-bound regression
- Static-router permutation and idle-connection checking
- 2,000 cycles of randomized five-port router traffic
- End-to-end queued-crossbar checking, including head-of-line blocking
- 1,500 cycles of randomized four-port queued-crossbar traffic
- Saturated queued-crossbar latency-bound regression
- End-to-end NoC reads, full-word writes, and write acknowledgements
- Parallel transactions to all memory banks in one static permutation
- 1,200 cycles of randomized NoC transactions with response backpressure
- A traffic-independent response bound of one schedule frame plus two cycles
- One deliberately traffic-dependent faulty schedule per scheduled component
- Maximum-distance read/write transactions through the registered 4x4 XY mesh
- Conflict checks for all 48 statically reserved request/response circuits
- A 12-cycle resource-congestion lower bound and an exact backtracking
  construction that attains it
- Conflict-free schedule construction for every frame length from 12 through 24
- 5,200 cycles of randomized mesh traffic checked against a memory oracle
- Up to ten simultaneous packets and nine active links in the minimum-frame trace
- Stalled-response stability and a 26-cycle accepted-request bound
- A traffic-dependent faulty mesh schedule detected by the checker
- A 12-processor distributed dot product using all four memories; result 364
  after 227, 199, and 207 simulated cycles for 12-, 14-, and 16-cycle frames
- A 12/14/16-cycle comparison separating worst-case latency, randomized
  throughput, application mapping, and synthesized area

The complete suite currently contains 35 tests. Randomized checks sweep edge,
non-power-of-two, and larger parameter combinations rather than exercising only
one instance per generator. Verilator lint, generic Yosys synthesis, and iCE40
technology mapping cover all default configurations. Generated RTL and reports
are ignored by Git and must not be committed.

The tests provide empirical evidence for the configurations and traces that
are executed. They do not constitute formal verification.

## Reproduce the independent generation trials

With an authenticated Codex CLI, Python 3, sbt, Verilator, and Yosys, run the
three fresh-context trials for each component:

```sh
python3 experiments/run-generation.py --task tdma-arbiter --model gpt-6-astra --effort medium --runs 3
python3 experiments/run-generation.py --task predictable-fifo --model gpt-6-astra --effort medium --runs 3
```

The [experiment protocol](experiments/protocol.md) explains the held-out
checks and repair budget and describes the broader planned evaluation. The
runner saves prompts, candidate sources, logs, and outcomes under
`experiments/runs/`, which Git ignores.
