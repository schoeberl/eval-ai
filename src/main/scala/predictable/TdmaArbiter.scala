package predictable

import chisel3._
import chisel3.util.{PopCount, UIntToOH, log2Ceil}

/** A non-work-conserving TDMA arbiter with a traffic-independent schedule.
  *
  * Each client owns one fixed-length slot per frame. An unused slot remains
  * idle so that requests cannot alter the timing observed by other clients.
  */
class TdmaArbiter(val clients: Int, val slotLength: Int) extends Module {
  require(clients >= 2, "clients must be at least two")
  require(slotLength >= 1, "slotLength must be positive")

  private val ownerWidth = math.max(1, log2Ceil(clients))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))

  val io = IO(new Bundle {
    val request = Input(Vec(clients, Bool()))
    val grant = Output(UInt(clients.W))
    val grantValid = Output(Bool())
    val slotOwner = Output(UInt(ownerWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
  })

  val owner = RegInit(0.U(ownerWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))

  val ownerGrant = UIntToOH(owner, clients) & io.request.asUInt
  io.grant := ownerGrant
  io.grantValid := ownerGrant.orR
  io.slotOwner := owner
  io.cycleInSlot := cycle

  when(cycle === (slotLength - 1).U) {
    cycle := 0.U
    when(owner === (clients - 1).U) {
      owner := 0.U
    }.otherwise {
      owner := owner + 1.U
    }
  }.otherwise {
    cycle := cycle + 1.U
  }

  when(!reset.asBool) {
    assert(PopCount(io.grant) <= 1.U, "multiple clients were granted")
    assert(
      (io.grant & ~io.request.asUInt) === 0.U,
      "a non-requesting client was granted"
    )
    assert(io.grantValid === io.grant.orR, "grantValid disagrees with grant")
  }
}
