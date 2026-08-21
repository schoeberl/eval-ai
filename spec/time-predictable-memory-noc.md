# Time-predictable memory NoC contract

This component connects `nodes` transaction initiators to the same number of
independent, word-addressed memory banks. Requests and responses use coupled
static permutations. Traffic can leave slots idle but cannot move, borrow, or
delay another initiator's service opportunity.

## Parameters

- `nodes >= 2`: number of initiators and memory banks.
- `wordsPerBank >= 2`: full words stored in each bank.
- `dataWidth >= 1`: width of a full-word read or write.
- `slotLength >= 1`: cycles per static permutation.
- A schedule frame contains `nodes * slotLength` cycles.

## Interface

- `requestValid(i)`, `requestReady(i)`: initiator request handshake.
- `requestWrite(i)`: selects a full-word write instead of a read.
- `requestDestination(i)`: destination memory bank.
- `requestAddress(i)`: local word address within the selected bank.
- `requestWriteData(i)`: full word written by a write transaction.
- `responseValid(i)`, `responseReady(i)`: response handshake.
- `responseWrite(i)`: distinguishes a write acknowledgement from read data.
- `responseReadData(i)`: data for a read; zero for a write acknowledgement.
- `phase`, `cycleInSlot`: current traffic-independent request schedule.
- `bankRequestValid(b)`: observable request execution at memory bank `b`.

## Functional contract

1. An initiator has at most one accepted transaction outstanding.
2. An accepted read returns the word most recently written to its bank and
   local address. As with an ordinary FPGA memory, power-up contents are not
   specified; software initializes locations before reading them.
3. An accepted write updates exactly one full word and returns one write
   acknowledgement.
4. A response is delivered exactly once to the initiator that issued its
   request and remains stable until accepted.
5. Requests to different banks may execute in parallel.
6. Destinations and local addresses outside their configured ranges are not
   accepted.

## Timing contract

1. Reset selects phase zero and cycle zero.
2. Each phase lasts exactly `slotLength` cycles. Phases advance modulo `nodes`
   independently of requests, responses, and response backpressure.
3. In phase `p`, initiator `i` is connected to bank `(i + p) mod nodes`.
4. A pending request executes in the first cycle whose permutation selects its
   bank. Empty connections remain idle.
5. A bank produces its response one cycle after execution. The inverse of the
   delayed request permutation returns all bank responses without arbitration.
6. The initiator registers the returned response for stable ready/valid
   delivery one cycle later.
7. A request accepted in cycle `c` produces `responseValid` no later than
   `c + nodes * slotLength + 2`, independently of other traffic.
8. Response backpressure can extend completion at that initiator, but cannot
   change the global schedule or the service bound of other initiators.

The initial implementation deliberately uses one outstanding transaction per
initiator and full-word accesses. These restrictions make lossless operation
and its latency bound explicit; future extensions can add tagged outstanding
transactions and byte enables with a corresponding credit contract.
