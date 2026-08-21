# Time-predictable 4x4 memory mesh contract

This component is the first multi-hop demonstrator. Sixteen registered routers
form a bidirectional 4x4 mesh. Four synchronous memories occupy the corners,
and twelve processor initiators occupy the remaining tiles. Deterministic XY
routing and a global processor TDMA schedule remove dynamic arbitration from
the initial design.

## Topology

Tiles are numbered in row-major order. Memories occupy `(0,0)`, `(3,0)`,
`(0,3)`, and `(3,3)`. Processor identifiers `0` through `11` fill the other
tiles in row-major order. Neighboring routers have one registered channel in
each direction. The maximum processor-to-memory Manhattan distance is five
hops.

## Parameters

- `wordsPerMemory >= 12`: full words in each memory.
- `dataWidth >= 1`: full-word request and response width.
- `slotLength >= 15`: cycles reserved for each processor slot.
- The default slot length is 16 cycles.
- One frame contains `12 * slotLength` cycles.

## Transaction interface

Each processor has a ready/valid request channel carrying a memory identifier,
local word address, read/write command, and write data. Each processor also has
a ready/valid response channel. Writes return an acknowledgement with zero
response data. A processor may have at most one accepted transaction
outstanding.

## Functional contract

1. An accepted request is injected only in its processor's assigned slot.
2. Requests use deterministic X-then-Y routing to the selected corner memory.
3. Reads return the most recently written word at the selected memory and
   local address. Power-up memory contents are unspecified.
4. Writes update one full word and return one acknowledgement.
5. Responses follow a deterministic XY path to the issuing processor.
6. A response remains stable until the processor accepts it.
7. Local addresses outside the configured memory are not accepted. The
   two-bit memory field encodes exactly the four implemented memories.

## Timing contract

1. Reset selects processor zero and cycle zero of its slot.
2. Slot time advances independently of requests, memory contents, and response
   backpressure. Empty processor slots remain idle.
3. At most one packet is present in the mesh. Consequently no router performs
   traffic-dependent arbitration.
4. Each router advances a packet by one hop per cycle.
5. A memory access takes one cycle, and endpoint response capture takes one
   cycle.
6. A maximum-distance transaction raises response valid 14 cycles after its
   slot begins: five request hops, endpoint/router cycles, five response hops,
   and response capture.
7. A request accepted in cycle `c` raises response valid no later than
   `c + 12 * slotLength + 14`.
8. Response backpressure can delay acceptance at that processor but cannot
   affect the mesh schedule or another processor's bound.

This deliberately low-throughput baseline establishes a simple, auditable
multi-hop bound. Later work can overlap non-conflicting routes using an
offline-generated static schedule while preserving the same endpoint protocol.
