package predictable

import chisel3._
import chisel3.util.{Cat, log2Ceil}

/** Input-queued crossbar governed by a traffic-independent cyclic schedule. */
class StaticQueuedCrossbar(
    val ports: Int,
    val depth: Int,
    val dataWidth: Int,
    val slotLength: Int
) extends Module {
  require(ports >= 2, "ports must be at least two")
  require(depth >= 2, "depth must be at least two")
  require(dataWidth >= 1, "dataWidth must be positive")
  require(slotLength >= 1, "slotLength must be positive")

  private val portWidth = math.max(1, log2Ceil(ports))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))
  private val countWidth = math.max(1, log2Ceil(depth + 1))
  private val flitWidth = portWidth + dataWidth

  val io = IO(new Bundle {
    val enqValid = Input(Vec(ports, Bool()))
    val enqData = Input(Vec(ports, UInt(dataWidth.W)))
    val enqDestination = Input(Vec(ports, UInt(portWidth.W)))
    val enqReady = Output(Vec(ports, Bool()))

    val outValid = Output(Vec(ports, Bool()))
    val outData = Output(Vec(ports, UInt(dataWidth.W)))
    val outSource = Output(Vec(ports, UInt(portWidth.W)))

    val occupancy = Output(Vec(ports, UInt(countWidth.W)))
    val phase = Output(UInt(portWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
  })

  val phase = RegInit(0.U(portWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  val send = Wire(Vec(ports, Bool()))
  val headData = Wire(Vec(ports, UInt(dataWidth.W)))

  io.phase := phase
  io.cycleInSlot := cycle

  for (input <- 0 until ports) {
    val fifo = Module(new PredictableFifo(depth, flitWidth))
    fifo.io.enqValid := io.enqValid(input)
    fifo.io.enqData := Cat(io.enqDestination(input), io.enqData(input))
    io.enqReady(input) := fifo.io.enqReady
    io.occupancy(input) := fifo.io.occupancy

    val widePhase = Wire(UInt((portWidth + 1).W))
    widePhase := phase
    val unwrappedOutput = input.U((portWidth + 1).W) + widePhase
    val scheduledOutput = Mux(
      unwrappedOutput >= ports.U,
      unwrappedOutput - ports.U,
      unwrappedOutput
    )(portWidth - 1, 0)
    val headDestination = fifo.io.deqData(flitWidth - 1, dataWidth)
    headData(input) := fifo.io.deqData(dataWidth - 1, 0)
    send(input) := fifo.io.deqValid && headDestination === scheduledOutput
    fifo.io.deqReady := send(input)

    when(!reset.asBool && io.enqValid(input) && io.enqReady(input)) {
      assert(io.enqDestination(input) < ports.U, "destination is outside the port range")
    }
  }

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
    io.outValid(output) := send(source)
    io.outData(output) := Mux(send(source), headData(source), 0.U)
  }

  when(cycle === (slotLength - 1).U) {
    cycle := 0.U
    phase := Mux(phase === (ports - 1).U, 0.U, phase + 1.U)
  }.otherwise {
    cycle := cycle + 1.U
  }

  when(!reset.asBool) {
    assert(phase < ports.U, "crossbar phase is outside the schedule")
  }
}
