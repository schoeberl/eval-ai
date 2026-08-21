package predictable

import chisel3._
import chisel3.util.log2Ceil

/** A buffered source interface with one traffic-independent transmit slot. */
class ScheduledNetworkInterface(
    val depth: Int,
    val dataWidth: Int,
    val period: Int,
    val slotOffset: Int
) extends Module {
  require(depth >= 2, "depth must be at least two")
  require(dataWidth >= 1, "dataWidth must be positive")
  require(period >= 1, "period must be positive")
  require(slotOffset >= 0 && slotOffset < period, "slotOffset must be in the period")

  private val cycleWidth = math.max(1, log2Ceil(period))
  private val countWidth = math.max(1, log2Ceil(depth + 1))

  val io = IO(new Bundle {
    val enqValid = Input(Bool())
    val enqData = Input(UInt(dataWidth.W))
    val enqReady = Output(Bool())

    val outValid = Output(Bool())
    val outData = Output(UInt(dataWidth.W))
    val cycleInPeriod = Output(UInt(cycleWidth.W))
    val occupancy = Output(UInt(countWidth.W))
  })

  val cycle = RegInit(0.U(cycleWidth.W))
  val fifo = Module(new PredictableFifo(depth, dataWidth))
  val assignedSlot = cycle === slotOffset.U

  fifo.io.enqValid := io.enqValid
  fifo.io.enqData := io.enqData
  io.enqReady := fifo.io.enqReady

  fifo.io.deqReady := assignedSlot
  io.outValid := assignedSlot && fifo.io.deqValid
  io.outData := Mux(io.outValid, fifo.io.deqData, 0.U)
  io.cycleInPeriod := cycle
  io.occupancy := fifo.io.occupancy

  when(cycle === (period - 1).U) {
    cycle := 0.U
  }.otherwise {
    cycle := cycle + 1.U
  }

  when(!reset.asBool) {
    assert(!io.outValid || assignedSlot, "transmission occurred outside the assigned slot")
    assert(io.outValid === (assignedSlot && fifo.io.deqValid))
  }
}
