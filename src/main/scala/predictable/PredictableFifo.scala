package predictable

import chisel3._
import chisel3.util.log2Ceil

/** A bounded FIFO with deliberately conservative, cycle-explicit behavior.
  *
  * There is no empty-state bypass and no full-state replacement. Therefore an
  * enqueue into an empty FIFO becomes visible on the following cycle, and a
  * full FIFO rejects an enqueue even if a dequeue occurs in the same cycle.
  */
class PredictableFifo(val depth: Int, val dataWidth: Int) extends Module {
  require(depth >= 2, "depth must be at least two")
  require(dataWidth >= 1, "dataWidth must be positive")

  private val pointerWidth = math.max(1, log2Ceil(depth))
  private val countWidth = math.max(1, log2Ceil(depth + 1))

  val io = IO(new Bundle {
    val enqValid = Input(Bool())
    val enqData = Input(UInt(dataWidth.W))
    val enqReady = Output(Bool())

    val deqReady = Input(Bool())
    val deqValid = Output(Bool())
    val deqData = Output(UInt(dataWidth.W))

    val occupancy = Output(UInt(countWidth.W))
  })

  val storage = Reg(Vec(depth, UInt(dataWidth.W)))
  val readPointer = RegInit(0.U(pointerWidth.W))
  val writePointer = RegInit(0.U(pointerWidth.W))
  val count = RegInit(0.U(countWidth.W))

  io.enqReady := count < depth.U
  io.deqValid := count =/= 0.U
  io.deqData := Mux(io.deqValid, storage(readPointer), 0.U)
  io.occupancy := count

  val enqueue = io.enqValid && io.enqReady
  val dequeue = io.deqReady && io.deqValid

  when(enqueue) {
    storage(writePointer) := io.enqData
    writePointer := Mux(writePointer === (depth - 1).U, 0.U, writePointer + 1.U)
  }

  when(dequeue) {
    readPointer := Mux(readPointer === (depth - 1).U, 0.U, readPointer + 1.U)
  }

  when(enqueue =/= dequeue) {
    count := Mux(enqueue, count + 1.U, count - 1.U)
  }

  when(!reset.asBool) {
    assert(count <= depth.U, "FIFO occupancy exceeded its capacity")
    assert(io.enqReady === (count < depth.U), "enqueue readiness is inconsistent")
    assert(io.deqValid === (count =/= 0.U), "dequeue validity is inconsistent")
  }
}
