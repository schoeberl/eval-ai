package predictable

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.log2Ceil
import org.scalatest.funspec.AnyFunSpec

import scala.collection.immutable.Queue
import scala.util.Random

class ScheduledNetworkInterfaceSpec extends AnyFunSpec with ChiselSim {
  private case class Inputs(enqValid: Boolean, enqData: Int)
  private case class Model(queue: Queue[Int] = Queue.empty, cycle: Int = 0)

  private def driveAndCheck(
      dut: ScheduledNetworkInterface,
      inputs: Inputs,
      model: Model,
      depth: Int,
      period: Int,
      slotOffset: Int
  ): Model = {
    dut.io.enqValid.poke(inputs.enqValid.B)
    dut.io.enqData.poke(inputs.enqData.U)

    val enqueue = inputs.enqValid && model.queue.size < depth
    val transmit = model.cycle == slotOffset && model.queue.nonEmpty
    assert(dut.io.enqReady.peek().litToBoolean == (model.queue.size < depth))
    assert(dut.io.outValid.peek().litToBoolean == transmit)
    assert(dut.io.cycleInPeriod.peek().litValue.toInt == model.cycle)
    assert(dut.io.occupancy.peek().litValue.toInt == model.queue.size)
    if (transmit) {
      assert(dut.io.outData.peek().litValue.toInt == model.queue.head)
    } else {
      assert(dut.io.outData.peek().litValue.toInt == 0)
    }

    val afterTransmit = if (transmit) model.queue.dequeue._2 else model.queue
    val nextQueue = if (enqueue) afterTransmit.enqueue(inputs.enqData) else afterTransmit
    dut.clock.step()
    Model(nextQueue, (model.cycle + 1) % period)
  }

  describe("ScheduledNetworkInterface") {
    it("emits queued words in order only in its assigned slot") {
      val (depth, period, slotOffset) = (4, 4, 1)
      simulate(new ScheduledNetworkInterface(depth, 8, period, slotOffset)) { dut =>
        var model = Model()
        for (cycle <- 0 until 16) {
          val input = Inputs(cycle < 4, 40 + cycle)
          model = driveAndCheck(dut, input, model, depth, period, slotOffset)
        }
        assert(model.queue.isEmpty)
      }
    }

    it("keeps schedule phase across idle assigned slots") {
      val (depth, period, slotOffset) = (3, 5, 2)
      simulate(new ScheduledNetworkInterface(depth, 8, period, slotOffset)) { dut =>
        var model = Model()
        for (cycle <- 0 until 17) {
          val input = Inputs(cycle == 8, 77)
          model = driveAndCheck(dut, input, model, depth, period, slotOffset)
        }
        assert(model.queue.isEmpty)
      }
    }

    it("matches a queue and schedule model over randomized traffic") {
      val random = new Random(0x51ced)

      Seq((2, 1, 0, 500), (3, 4, 0, 750), (5, 7, 3, 1250)).foreach {
        case (depth, period, slotOffset, cycles) =>
          simulate(new ScheduledNetworkInterface(depth, 16, period, slotOffset)) { dut =>
            var model = Model()
            for (_ <- 0 until cycles) {
              val input = Inputs(random.nextBoolean(), random.nextInt(1 << 16))
              model = driveAndCheck(dut, input, model, depth, period, slotOffset)
            }
          }
        }
    }

    it("keeps accepted-word latency within depth times period under saturation") {
      val (depth, period, slotOffset) = (4, 4, 1)
      simulate(new ScheduledNetworkInterface(depth, 16, period, slotOffset)) { dut =>
        var accepted = Queue.empty[(Int, Int)]
        var nextData = 1
        var maximumLatency = 0

        for (cycle <- 0 until 100) {
          dut.io.enqValid.poke(true.B)
          dut.io.enqData.poke(nextData.U)

          val willAccept = dut.io.enqReady.peek().litToBoolean
          val willTransmit = dut.io.outValid.peek().litToBoolean
          val afterTransmit = if (willTransmit) {
            assert(accepted.nonEmpty)
            val ((expectedData, acceptedAt), remainder) = accepted.dequeue
            assert(dut.io.outData.peek().litValue.toInt == expectedData)
            val latency = cycle - acceptedAt
            maximumLatency = math.max(maximumLatency, latency)
            assert(latency <= depth * period)
            remainder
          } else {
            accepted
          }

          accepted = if (willAccept) {
            nextData += 1
            afterTransmit.enqueue((nextData - 1, cycle))
          } else {
            afterTransmit
          }
          dut.clock.step()
        }

        assert(maximumLatency > 0)
        assert(maximumLatency <= depth * period)
      }
    }

    it("detects a traffic-dependent schedule mutation") {
      val period = 4
      val slotOffset = 1
      simulate(new TrafficDependentInterfaceMutant(8, period, slotOffset)) { dut =>
        var expectedCycle = 0
        var mutationDetected = false
        for (cycle <- 0 until 10) {
          dut.io.enqValid.poke((cycle == 3).B)
          dut.io.enqData.poke(99.U)
          mutationDetected ||= dut.io.cycleInPeriod.peek().litValue.toInt != expectedCycle
          dut.clock.step()
          expectedCycle = (expectedCycle + 1) % period
        }
        assert(mutationDetected, "the schedule checker missed the mutation")
      }
    }
  }
}

/** Test-only mutant: schedule time stops while the transmit buffer is empty. */
private class TrafficDependentInterfaceMutant(
    dataWidth: Int,
    period: Int,
    slotOffset: Int
) extends Module {
  private val cycleWidth = math.max(1, log2Ceil(period))
  val io = IO(new Bundle {
    val enqValid = Input(Bool())
    val enqData = Input(UInt(dataWidth.W))
    val cycleInPeriod = Output(UInt(cycleWidth.W))
  })

  val occupied = RegInit(false.B)
  val cycle = RegInit(0.U(cycleWidth.W))
  io.cycleInPeriod := cycle

  when(io.enqValid) {
    occupied := true.B
  }
  when(occupied && cycle === slotOffset.U) {
    occupied := false.B
  }
  when(occupied) {
    cycle := Mux(cycle === (period - 1).U, 0.U, cycle + 1.U)
  }
}
