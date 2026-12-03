# Bounded FIFO generation

Implement the attached contract using Scala 2.13.18 and Chisel 7.7.0. Use
package `predictable` and class `PredictableFifo(val depth: Int, val dataWidth: Int)`
extending `chisel3.Module`. Expose the following ports under `io`:

- `enqValid` and `deqReady`: inputs of type `Bool()`
- `enqData`: input `UInt(dataWidth.W)`
- `enqReady` and `deqValid`: outputs of type `Bool()`
- `deqData`: output `UInt(dataWidth.W)`
- `occupancy`: output `UInt` of width `max(1, log2Ceil(depth + 1))`

Use the contract and interface as the sole sources of design information.
Do not invoke tools, inspect files, or consult existing implementations.
Return only the complete Scala source, optionally in one Scala code fence.
