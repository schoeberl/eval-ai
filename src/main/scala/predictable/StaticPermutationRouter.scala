package predictable

import chisel3._
import chisel3.util.log2Ceil

/** An unbuffered crossbar that cycles through traffic-independent permutations. */
class StaticPermutationRouter(
    val ports: Int,
    val dataWidth: Int,
    val slotLength: Int
) extends Module {
  require(ports >= 2, "ports must be at least two")
  require(dataWidth >= 1, "dataWidth must be positive")
  require(slotLength >= 1, "slotLength must be positive")

  private val portWidth = math.max(1, log2Ceil(ports))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))

  val io = IO(new Bundle {
    val inValid = Input(Vec(ports, Bool()))
    val inData = Input(Vec(ports, UInt(dataWidth.W)))
    val outValid = Output(Vec(ports, Bool()))
    val outData = Output(Vec(ports, UInt(dataWidth.W)))
    val outSource = Output(Vec(ports, UInt(portWidth.W)))
    val phase = Output(UInt(portWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
  })

  val phase = RegInit(0.U(portWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  io.phase := phase
  io.cycleInSlot := cycle

  for (output <- 0 until ports) {
    val widePhase = Wire(UInt((portWidth + 1).W))
    widePhase := phase
    val unwrappedSource = (output + ports).U((portWidth + 1).W) - widePhase
    val source = Mux(
      unwrappedSource >= ports.U,
      unwrappedSource - ports.U,
      unwrappedSource
    )(portWidth - 1, 0)
    io.outSource(output) := source
    io.outValid(output) := io.inValid(source)
    io.outData(output) := Mux(io.inValid(source), io.inData(source), 0.U)
  }

  when(cycle === (slotLength - 1).U) {
    cycle := 0.U
    phase := Mux(phase === (ports - 1).U, 0.U, phase + 1.U)
  }.otherwise {
    cycle := cycle + 1.U
  }

  when(!reset.asBool) {
    assert(phase < ports.U, "router phase is outside the schedule")
    for (output <- 0 until ports) {
      assert(io.outSource(output) < ports.U, "selected source is outside the port range")
      assert(io.outValid(output) === io.inValid(io.outSource(output)))
    }
  }
}
