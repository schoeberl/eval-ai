package predictable

import chisel3._
import chisel3.util.{Mux1H, PopCount}

object MeshPort {
  val Local = 0
  val North = 1
  val East = 2
  val South = 3
  val West = 4
  val Count = 5
}

class MeshTransactionPacket(
    val dataWidth: Int,
    val addressWidth: Int,
    val processorWidth: Int
) extends Bundle {
  val destinationX = UInt(2.W)
  val destinationY = UInt(2.W)
  val sourceProcessor = UInt(processorWidth.W)
  val memory = UInt(2.W)
  val address = UInt(addressWidth.W)
  val write = Bool()
  val response = Bool()
  val data = UInt(dataWidth.W)
}

/** One registered stage of deterministic X-then-Y mesh routing.
  *
  * The surrounding TDMA schedule guarantees that at most one input is valid,
  * so this router contains no traffic-dependent arbiter.
  */
class StaticXYMeshRouter(
    val x: Int,
    val y: Int,
    val dataWidth: Int,
    val addressWidth: Int,
    val processorWidth: Int
) extends Module {
  require(x >= 0 && x < 4)
  require(y >= 0 && y < 4)

  private def packetType = new MeshTransactionPacket(dataWidth, addressWidth, processorWidth)

  val io = IO(new Bundle {
    val inValid = Input(Vec(MeshPort.Count, Bool()))
    val inPacket = Input(Vec(MeshPort.Count, packetType))
    val outValid = Output(Vec(MeshPort.Count, Bool()))
    val outPacket = Output(packetType)
    val occupied = Output(Bool())
  })

  val occupied = RegInit(false.B)
  val packet = Reg(packetType)
  val incomingValid = io.inValid.asUInt.orR
  val incomingPacket = Mux1H(io.inValid.zip(io.inPacket))

  occupied := incomingValid
  when(incomingValid) {
    packet := incomingPacket
  }

  io.occupied := occupied
  io.outPacket := packet
  io.outValid := VecInit(Seq.fill(MeshPort.Count)(false.B))

  when(occupied) {
    when(packet.destinationX > x.U) {
      io.outValid(MeshPort.East) := true.B
    }.elsewhen(packet.destinationX < x.U) {
      io.outValid(MeshPort.West) := true.B
    }.elsewhen(packet.destinationY > y.U) {
      io.outValid(MeshPort.South) := true.B
    }.elsewhen(packet.destinationY < y.U) {
      io.outValid(MeshPort.North) := true.B
    }.otherwise {
      io.outValid(MeshPort.Local) := true.B
    }
  }

  when(!reset.asBool) {
    assert(PopCount(io.inValid) <= 1.U, "mesh router received multiple packets")
    assert(PopCount(io.outValid) <= 1.U, "mesh router duplicated a packet")
    when(occupied) {
      assert(packet.destinationX < 4.U && packet.destinationY < 4.U)
      if (x == 0) {
        assert(!io.outValid(MeshPort.West), "packet left the west mesh boundary")
      }
      if (x == 3) {
        assert(!io.outValid(MeshPort.East), "packet left the east mesh boundary")
      }
      if (y == 0) {
        assert(!io.outValid(MeshPort.North), "packet left the north mesh boundary")
      }
      if (y == 3) {
        assert(!io.outValid(MeshPort.South), "packet left the south mesh boundary")
      }
    }
  }
}
