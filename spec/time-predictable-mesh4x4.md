# Distributed-static 4x4 memory mesh contract

Sixteen registered routers form a bidirectional 4x4 mesh. Four synchronous
memories occupy the corners and twelve processor initiators occupy the other
tiles. Every router output has its own periodic TDM table. An elaboration-time
schedule reserves complete request and response circuits, allowing packets on
non-conflicting links to advance concurrently without run-time arbitration.

## Topology and parameters

- Tiles are numbered in row-major order.
- Memories occupy `(0,0)`, `(3,0)`, `(0,3)`, and `(3,3)`.
- Processor identifiers `0` through `11` fill the remaining tiles in row-major
  order.
- `wordsPerMemory >= 12` and `dataWidth >= 1`.
- The default static frame contains 12 cycles. This is the resource-congestion
  lower bound for the fixed endpoints and XY routes: every memory-local request
  capture resource is claimed once by each of the 12 processor circuits.
- The maximum processor-to-memory Manhattan distance is five hops.

## Offline schedule

1. Each of the 48 processor/memory pairs receives one launch phase per frame.
2. Requests and responses use deterministic X-then-Y paths.
3. A reservation advances by one link in each successive cycle. Local memory
   delivery, synchronous access, response injection, and processor delivery are
   included in the reservation.
4. For every router and phase, no two circuits select the same input or output.
   Endpoint injection conflicts are also prohibited.
5. A router output either forwards the input selected by its table or remains
   idle. Packet validity, destination, and backpressure cannot change the table
   or global phase.
6. Distinct inputs may be connected to distinct outputs in the same router and
   cycle. Multiple non-conflicting links and packets may therefore be active.
7. An unused reservation remains idle and is never reassigned dynamically.

## Transaction interface

Each processor has a ready/valid request channel carrying a two-bit memory
identifier, local word address, full-word read/write command, and write data.
The two-bit field encodes exactly the four memories. Each processor also has a
ready/valid response channel. Writes return an acknowledgement with zero data.
A processor may have at most one accepted transaction outstanding.

## Functional contract

1. An accepted request waits for the reserved launch phase of its selected
   processor/memory circuit.
2. Reads return the most recently written word at the selected memory and local
   address. Power-up contents are unspecified.
3. Writes update one full word and return one acknowledgement.
4. A response follows its statically reserved return circuit to the issuer and
   remains stable until accepted.
5. Local addresses outside the configured memory are not accepted.

## Timing contract

1. Reset selects phase zero. Phase advances modulo the frame length regardless
   of requests, idle circuits, memory contents, or response backpressure.
2. For a route of `d` hops, response valid is raised `2*d + 4` cycles after
   injection. The maximum is therefore 14 cycles for `d = 5`.
3. Every static resource can serve at most one circuit per phase. Each memory
   endpoint receives one circuit from every processor, so its request-capture
   resource has 12 claims and `F >= 12`. The exact constructive scheduler
   places all 48 circuits at `F = 12`, attaining this lower bound.
4. A request accepted in cycle `c` raises response valid no later than one frame
   plus 14 cycles after `c`. For the minimum 12-cycle frame, the bound is
   `c + 26`.
5. Response backpressure can delay acceptance at its processor, but cannot
   affect another circuit or the global phase.

This baseline uses a cyclic circuit schedule rather than buffering and dynamic
arbitration. Later work can optimize the offline placement objective or add
multiple outstanding transactions while retaining the same per-link tables.
