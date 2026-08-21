# TDMA arbiter timing contract

The first experiment is a non-work-conserving time-division multiplexing
(TDMA) arbiter with `clients` requesters and `slotLength` cycles per slot.

## Parameters

- `clients >= 2`
- `slotLength >= 1`
- A frame contains `clients * slotLength` cycles.

## Interface

- `request(i)`: client `i` requests service.
- `grant(i)`: client `i` is granted service in the current cycle.
- `grantValid`: at least one grant is active.
- `slotOwner`: client that owns the current slot.
- `cycleInSlot`: zero-based cycle index within the current slot.

## Functional contract

1. At most one grant is active in a cycle.
2. A client is granted only when it requests service and owns the current slot.
3. If the slot owner does not request service, the arbiter remains idle; another
   client cannot borrow the slot.
4. `grantValid` is true exactly when one grant is active.

## Timing contract

1. Reset starts at owner 0 and cycle 0 of its slot.
2. Each owner retains its slot for exactly `slotLength` cycles.
3. Owners advance in the fixed sequence `0, 1, ..., clients - 1, 0`.
4. The schedule is independent of all request inputs.
5. Every client receives one service opportunity in every frame.

The experiment validates this contract by comparison with an independent
cycle-level reference model over deterministic and randomized request traces.
It does not claim formal or exhaustive verification for arbitrary parameters.
