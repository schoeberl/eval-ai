# Bounded FIFO timing contract

The second experiment is a finite first-in, first-out buffer with explicit,
conservative boundary behavior. The design favors a simple cycle contract over
maximum throughput at the empty and full boundaries.

## Parameters

- `depth >= 2`
- `dataWidth >= 1`

## Interface

- `enqValid`, `enqData`, `enqReady`: enqueue ready/valid channel.
- `deqValid`, `deqData`, `deqReady`: dequeue ready/valid channel.
- `occupancy`: number of stored words at the start of the current cycle.

An enqueue occurs when `enqValid && enqReady`; a dequeue occurs when
`deqValid && deqReady`.

## Functional contract

1. Accepted words are returned exactly once and in acceptance order.
2. Occupancy is always between zero and `depth` inclusive.
3. A simultaneous accepted enqueue and dequeue preserves occupancy.
4. Reset empties the FIFO.

## Timing contract

1. `enqReady` is true exactly when occupancy is less than `depth`.
2. `deqValid` is true exactly when occupancy is nonzero.
3. There is no combinational empty-state bypass: an enqueue accepted while
   empty can first be observed on the next cycle.
4. There is no full-state replacement: an enqueue presented while full is not
   accepted, even if a dequeue is accepted in the same cycle. Capacity becomes
   available on the next cycle.
5. Once nonempty, the head word remains stable until a dequeue is accepted.

Validation compares each cycle with an independent software queue over directed
and seeded randomized traces. It is empirical testing, not formal proof.
