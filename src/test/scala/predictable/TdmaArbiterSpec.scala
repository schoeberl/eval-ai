package predictable

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.{UIntToOH, log2Ceil}
import org.scalatest.funspec.AnyFunSpec

import scala.util.Random

class TdmaArbiterSpec extends AnyFunSpec with ChiselSim {
  private case class ModelState(owner: Int = 0, cycleInSlot: Int = 0)

  private def nextState(
      state: ModelState,
      clients: Int,
      slotLength: Int
  ): ModelState = {
    if (state.cycleInSlot == slotLength - 1) {
      ModelState((state.owner + 1) % clients, 0)
    } else {
      state.copy(cycleInSlot = state.cycleInSlot + 1)
    }
  }

  private def driveAndCheck(
      dut: TdmaArbiter,
      requests: Seq[Boolean],
      state: ModelState
  ): Unit = {
    requests.zipWithIndex.foreach { case (request, client) =>
      dut.io.request(client).poke(request.B)
    }

    val expectedGrant = if (requests(state.owner)) 1 << state.owner else 0
    assert(dut.io.slotOwner.peek().litValue.toInt == state.owner)
    assert(dut.io.cycleInSlot.peek().litValue.toInt == state.cycleInSlot)
    assert(dut.io.grant.peek().litValue.toInt == expectedGrant)
    assert(dut.io.grantValid.peek().litToBoolean == (expectedGrant != 0))
  }

  describe("TdmaArbiter") {
    it("follows the fixed schedule when every client requests") {
      val clients = 4
      val slotLength = 2

      simulate(new TdmaArbiter(clients, slotLength)) { dut =>
        var state = ModelState()
        for (_ <- 0 until 3 * clients * slotLength) {
          driveAndCheck(dut, Seq.fill(clients)(true), state)
          dut.clock.step()
          state = nextState(state, clients, slotLength)
        }
      }
    }

    it("does not lend an unused slot to another requester") {
      val clients = 3
      val slotLength = 3

      simulate(new TdmaArbiter(clients, slotLength)) { dut =>
        var state = ModelState()
        for (_ <- 0 until 2 * clients * slotLength) {
          val requests = Seq(false, true, true)
          driveAndCheck(dut, requests, state)
          dut.clock.step()
          state = nextState(state, clients, slotLength)
        }
      }
    }

    it("matches the reference model over randomized request traces") {
      val random = new Random(0x5c4)

      Seq((2, 1, 250), (3, 2, 250), (5, 4, 500)).foreach {
        case (clients, slotLength, cycles) =>
          simulate(new TdmaArbiter(clients, slotLength)) { dut =>
            var state = ModelState()
            for (_ <- 0 until cycles) {
              val requests = Seq.fill(clients)(random.nextBoolean())
              driveAndCheck(dut, requests, state)
              dut.clock.step()
              state = nextState(state, clients, slotLength)
            }
          }
        }
    }

    it("detects a schedule mutation that skips the final client") {
      val clients = 4
      val slotLength = 2

      simulate(new SkippingClientMutant(clients, slotLength)) { dut =>
        Seq.range(0, clients).foreach(i => dut.io.request(i).poke(true.B))
        var state = ModelState()
        var mutationDetected = false

        for (_ <- 0 until 2 * clients * slotLength) {
          val expectedGrant = 1 << state.owner
          val observedGrant = dut.io.grant.peek().litValue.toInt
          mutationDetected ||= observedGrant != expectedGrant
          dut.clock.step()
          state = nextState(state, clients, slotLength)
        }

        assert(mutationDetected, "the reference checker missed the mutation")
      }
    }
  }
}
/** Test-only mutant: owner `clients - 2` wraps directly to zero. */
private class SkippingClientMutant(clients: Int, slotLength: Int) extends Module {
  require(clients >= 3)
  require(slotLength >= 1)

  private val ownerWidth = math.max(1, log2Ceil(clients))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))

  val io = IO(new Bundle {
    val request = Input(Vec(clients, Bool()))
    val grant = Output(UInt(clients.W))
  })

  val owner = RegInit(0.U(ownerWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  io.grant := UIntToOH(owner, clients) & io.request.asUInt

  when(cycle === (slotLength - 1).U) {
    cycle := 0.U
    when(owner === (clients - 2).U) {
      owner := 0.U
    }.otherwise {
      owner := owner + 1.U
    }
  }.otherwise {
    cycle := cycle + 1.U
  }
}
