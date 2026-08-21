# Static queued-crossbar timing contract

The fifth experiment integrates bounded input queues with a cyclic-permutation
crossbar. Each queued word carries a destination. A head word moves only when
the fixed permutation connects its input to that destination.

## Parameters

- `ports >= 2`
- `depth >= 2` words per input queue
- `dataWidth >= 1`
- `slotLength >= 1`
- A frame contains `ports * slotLength` cycles.

## Interface

- `enqValid(i)`, `enqData(i)`, `enqDestination(i)`, `enqReady(i)`: producer
  channel for input `i`.
- `outValid(o)`, `outData(o)`, `outSource(o)`: always-accepting output `o`.
- `occupancy(i)`: occupancy of input queue `i` at the start of the cycle.
- `phase`, `cycleInSlot`: current traffic-independent schedule state.

## Functional contract

1. Each input queue preserves acceptance order.
2. Output `o` in phase `p` is connected only to input
   `(o - p + ports) mod ports`.
3. A connected head word is emitted exactly when its destination equals its
   scheduled output.
4. A head word for another destination remains queued; later words cannot pass
   it. This deliberate head-of-line behavior keeps the implementation simple.
5. Accepted destinations must be in `0 .. ports - 1`.

## Timing contract

1. Reset empties every input queue and selects phase zero, cycle zero.
2. Each phase lasts exactly `slotLength` cycles and phase advances modulo
   `ports`, independently of queue state and traffic.
3. Every input is connected to every output once per frame.
4. A head word sees a service opportunity for its destination within one frame.
5. Queue enqueue behavior is conservative: a full queue does not accept a word
   in the same cycle that its head departs.
6. With always-accepting outputs, every accepted flit departs within
   `depth * ports * slotLength` cycles. This bound includes service for all
   possible older flits in its input queue.

Validation compares all queues, outputs, and schedule fields with an independent
cycle model over directed and seeded randomized traffic. It is not formal proof.
