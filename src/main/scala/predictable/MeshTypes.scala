package predictable

import chisel3._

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
  val sourceProcessor = UInt(processorWidth.W)
  val address = UInt(addressWidth.W)
  val write = Bool()
  val data = UInt(dataWidth.W)
}
