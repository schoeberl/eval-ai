# Prompt-to-Predictable RTL

This repository investigates whether an AI coding agent can generate
functionally correct, synthesizable, time-predictable hardware from explicit
cycle-level timing contracts.

The implementation uses Chisel. The benchmark currently contains a
non-work-conserving TDMA arbiter and a bounded FIFO with explicit empty/full
boundary timing. Their contracts are documented in
[spec/tdma-arbiter.md](spec/tdma-arbiter.md) and
[spec/predictable-fifo.md](spec/predictable-fifo.md).

## Requirements

- JDK 17 or newer
- sbt
- Verilator

## Run the experiment

```sh
sbt test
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

The tests provide empirical evidence for the configurations and traces that
are executed. They do not constitute formal verification.
