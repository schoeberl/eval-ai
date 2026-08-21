# Prompt-to-Predictable RTL

This repository investigates whether an AI coding agent can generate
functionally correct, synthesizable, time-predictable hardware from explicit
cycle-level timing contracts.

The implementation uses Chisel. The benchmark currently progresses through a
non-work-conserving TDMA arbiter, bounded FIFO, scheduled source network
interface, static-permutation router, and destination-aware queued crossbar.
Each component has an explicit functional and timing contract in [spec](spec/).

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
`predictable.EmitStaticQueuedCrossbar`.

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
- One deliberately traffic-dependent schedule mutant per scheduled component

The complete suite currently contains 22 tests. Randomized checks sweep edge,
non-power-of-two, and larger parameter combinations rather than exercising only
one instance per generator. Verilator lint, generic Yosys synthesis, and iCE40
technology mapping have been run on all five default configurations. Generated
RTL and reports are ignored by Git and must not be committed.

The tests provide empirical evidence for the configurations and traces that
are executed. They do not constitute formal verification.

## Controlled repeated generations

The current implementation is a pilot artifact, not a model success-rate
measurement. The preregisterable protocol, fixed task manifest, run-record
schema, and isolated prompt templates are in [experiments](experiments/).
Measured run outputs belong under `experiments/runs/` and are ignored by Git.
