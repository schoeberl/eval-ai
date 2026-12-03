# TDMA arbiter generation

Implement the attached contract using Scala 2.13.18 and Chisel 7.7.0. Use
package `predictable` and class `TdmaArbiter(val clients: Int, val slotLength: Int)`
extending `chisel3.Module`. Expose the following ports under `io`:

- `request`: input `Vec(clients, Bool())`
- `grant`: output `UInt(clients.W)`, with bit `i` corresponding to client `i`
- `grantValid`: output `Bool()`
- `slotOwner`: output `UInt` of width `max(1, log2Ceil(clients))`
- `cycleInSlot`: output `UInt` of width `max(1, log2Ceil(slotLength))`

Use the contract and interface as the sole sources of design information.
Do not invoke tools, inspect files, or consult existing implementations.
Return only the complete Scala source, optionally in one Scala code fence.
