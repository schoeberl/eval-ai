# Scheduled network-interface timing contract

The third experiment is a buffered source network interface that may transmit
one word in a fixed slot of every period. It connects a ready/valid producer to
a statically scheduled, always-accepting link.

## Parameters

- `depth >= 2`: transmit FIFO capacity.
- `dataWidth >= 1`: word width.
- `period >= 1`: schedule period in cycles.
- `slotOffset` is in `0 .. period - 1`.

## Interface

- `enqValid`, `enqData`, `enqReady`: producer ready/valid channel.
- `outValid`, `outData`: scheduled link output without backpressure.
- `cycleInPeriod`: current zero-based schedule cycle.
- `occupancy`: number of buffered words at the start of the cycle.

## Functional contract

1. Accepted words are emitted exactly once and in acceptance order.
2. At most one word is emitted per cycle.
3. Reset empties the buffer and selects schedule cycle zero.

## Timing contract

1. Schedule cycles advance modulo `period`, independently of producer traffic.
2. `outValid` can be true only when `cycleInPeriod == slotOffset`.
3. If the buffer is nonempty in the assigned slot, its head is emitted.
4. An empty assigned slot remains idle; it is not moved or recovered later.
5. There is no empty-state bypass. A word accepted during an empty assigned
   slot cannot depart until a later assigned slot.
6. The FIFO uses the conservative full/empty behavior in
   `predictable-fifo.md`.
7. With an always-accepting link, every accepted word departs within
   `depth * period` cycles. At most `depth - 1` older words can precede it, and
   each word consumes at most one period of service time.

Validation compares every cycle with an independent queue and modulo-counter
model over directed and seeded randomized traces. It is not formal proof.
