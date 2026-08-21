# Static-permutation router timing contract

The fourth experiment is an unbuffered multiport router whose crossbar follows
a fixed sequence of cyclic permutations. It targets an always-accepting,
statically scheduled network; there is deliberately no backpressure or dynamic
arbitration.

## Parameters

- `ports >= 2`
- `dataWidth >= 1`
- `slotLength >= 1`
- A frame contains `ports * slotLength` cycles.

## Interface

- `inValid(i)`, `inData(i)`: input word offered by port `i`.
- `outValid(o)`, `outData(o)`: word delivered to output `o`.
- `outSource(o)`: input selected for output `o` in the current phase.
- `phase`: current cyclic permutation.
- `cycleInSlot`: zero-based cycle within the current phase.

## Functional contract

1. For output `o` in phase `p`, the selected input is
   `(o - p + ports) mod ports`.
2. Every input is connected to exactly one output and every output to exactly
   one input in each cycle.
3. An output is valid exactly when its scheduled input is valid.
4. An invalid input leaves only its scheduled output idle; traffic is never
   rerouted to fill an unused connection.

## Timing contract

1. Reset selects phase zero and cycle zero of its slot.
2. Each phase lasts exactly `slotLength` cycles.
3. Phases advance modulo `ports`, independently of all input-valid signals.
4. Every input is connected to every output for `slotLength` consecutive cycles
   once per frame.
5. The router is combinational from inputs to outputs within a schedule cycle;
   schedule state changes only at the clock edge.

Validation compares every output and schedule-state field with an independent
cycle model over directed and seeded randomized traces. It is not formal proof.
