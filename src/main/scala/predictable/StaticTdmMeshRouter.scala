package predictable

import chisel3._
import chisel3.util.{PopCount, log2Ceil}

/** Five-port registered router controlled only by an elaboration-time TDM table. */
class StaticTdmMeshRouter(
    val dataWidth: Int,
    val addressWidth: Int,
    val processorWidth: Int,
    val frameLength: Int,
    val schedule: Vector[Vector[Int]]
) extends Module {
  require(schedule.size == MeshPort.Count)
  require(schedule.forall(_.size == frameLength))
  require(schedule.flatten.forall(selection => selection >= 0 && selection <= MeshPort.Count))
  for (phase <- 0 until frameLength) {
    val selected = schedule.map(_(phase)).filter(_ < MeshPort.Count)
    require(selected.distinct.size == selected.size, s"input duplicated in router phase $phase")
  }

  private val phaseWidth = math.max(1, log2Ceil(frameLength))
  private val selectionWidth = math.max(1, log2Ceil(MeshPort.Count + 1))
  private def packetType = new MeshTransactionPacket(dataWidth, addressWidth, processorWidth)

  val io = IO(new Bundle {
    val phase = Input(UInt(phaseWidth.W))
    val inValid = Input(Vec(MeshPort.Count, Bool()))
    val inPacket = Input(Vec(MeshPort.Count, packetType))
    val outValid = Output(Vec(MeshPort.Count, Bool()))
    val outPacket = Output(Vec(MeshPort.Count, packetType))
    val occupiedInputs = Output(UInt(log2Ceil(MeshPort.Count + 1).W))
  })

  val inputValid = RegInit(VecInit(Seq.fill(MeshPort.Count)(false.B)))
  val inputPacket = Reg(Vec(MeshPort.Count, packetType))
  val dequeued = Wire(Vec(MeshPort.Count, Bool()))
  dequeued := VecInit(Seq.fill(MeshPort.Count)(false.B))

  for (output <- 0 until MeshPort.Count) {
    val table = VecInit(schedule(output).map(_.U(selectionWidth.W)))
    val selection = table(io.phase)
    val scheduled = selection < MeshPort.Count.U
    val valid = scheduled && inputValid(selection)
    io.outValid(output) := valid
    io.outPacket(output) := Mux(valid, inputPacket(selection), 0.U.asTypeOf(packetType))
    when(valid) {
      dequeued(selection) := true.B
    }
  }

  for (input <- 0 until MeshPort.Count) {
    when(io.inValid(input)) {
      assert(!inputValid(input) || dequeued(input), "static mesh input register overflow")
      inputPacket(input) := io.inPacket(input)
    }
    inputValid(input) := (inputValid(input) && !dequeued(input)) || io.inValid(input)
  }

  io.occupiedInputs := PopCount(inputValid)
  when(!reset.asBool) {
    assert(io.phase < frameLength.U)
    assert(PopCount(dequeued) === PopCount(io.outValid), "static schedule duplicated an input")
  }
}
