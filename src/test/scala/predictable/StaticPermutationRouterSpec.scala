package predictable

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.log2Ceil
import org.scalatest.funspec.AnyFunSpec

import scala.util.Random

class StaticPermutationRouterSpec extends AnyFunSpec with ChiselSim {
  private case class Model(phase: Int = 0, cycleInSlot: Int = 0)

  private def nextState(model: Model, ports: Int, slotLength: Int): Model = {
    if (model.cycleInSlot == slotLength - 1) {
      Model((model.phase + 1) % ports, 0)
    } else {
      model.copy(cycleInSlot = model.cycleInSlot + 1)
    }
  }

  private def driveAndCheck(
      dut: StaticPermutationRouter,
      valid: Seq[Boolean],
      data: Seq[Int],
      model: Model,
      ports: Int
  ): Unit = {
    for (input <- 0 until ports) {
      dut.io.inValid(input).poke(valid(input).B)
      dut.io.inData(input).poke(data(input).U)
    }

    assert(dut.io.phase.peek().litValue.toInt == model.phase)
    assert(dut.io.cycleInSlot.peek().litValue.toInt == model.cycleInSlot)
    val observedSources = (0 until ports).map(dut.io.outSource(_).peek().litValue.toInt)
    assert(observedSources.distinct.size == ports, "schedule is not a permutation")

    for (output <- 0 until ports) {
      val source = (output - model.phase + ports) % ports
      assert(observedSources(output) == source)
      assert(dut.io.outValid(output).peek().litToBoolean == valid(source))
      val expectedData = if (valid(source)) data(source) else 0
      assert(dut.io.outData(output).peek().litValue.toInt == expectedData)
    }
  }

  describe("StaticPermutationRouter") {
    it("cycles through every permutation with continuously valid inputs") {
      val (ports, slotLength) = (3, 2)
      simulate(new StaticPermutationRouter(ports, 8, slotLength)) { dut =>
        var model = Model()
        for (cycle <- 0 until 2 * ports * slotLength) {
          val data = (0 until ports).map(input => 10 * input + cycle)
          driveAndCheck(dut, Seq.fill(ports)(true), data, model, ports)
          dut.clock.step()
          model = nextState(model, ports, slotLength)
        }
      }
    }

    it("leaves only the scheduled destination idle for an invalid input") {
      val (ports, slotLength) = (4, 1)
      simulate(new StaticPermutationRouter(ports, 8, slotLength)) { dut =>
        var model = Model()
        for (cycle <- 0 until 2 * ports) {
          val valid = Seq(true, false, true, true)
          val data = (0 until ports).map(input => 20 * input + cycle)
          driveAndCheck(dut, valid, data, model, ports)
          assert((0 until ports).count(dut.io.outValid(_).peek().litToBoolean) == 3)
          dut.clock.step()
          model = nextState(model, ports, slotLength)
        }
      }
    }

    it("matches the permutation model over randomized traffic") {
      val random = new Random(0x70a7e)

      Seq((2, 1, 400), (3, 2, 600), (5, 3, 1000)).foreach {
        case (ports, slotLength, cycles) =>
          simulate(new StaticPermutationRouter(ports, 16, slotLength)) { dut =>
            var model = Model()
            for (_ <- 0 until cycles) {
              val valid = Seq.fill(ports)(random.nextBoolean())
              val data = Seq.fill(ports)(random.nextInt(1 << 16))
              driveAndCheck(dut, valid, data, model, ports)
              dut.clock.step()
              model = nextState(model, ports, slotLength)
            }
          }
        }
    }

    it("detects a traffic-dependent phase mutation") {
      val (ports, slotLength) = (3, 2)
      simulate(new TrafficDependentRouterMutant(ports, slotLength)) { dut =>
        var model = Model()
        var mutationDetected = false
        for (cycle <- 0 until 10) {
          dut.io.inputActivity.poke((cycle >= 3).B)
          mutationDetected ||= dut.io.phase.peek().litValue.toInt != model.phase
          mutationDetected ||= dut.io.cycleInSlot.peek().litValue.toInt != model.cycleInSlot
          dut.clock.step()
          model = nextState(model, ports, slotLength)
        }
        assert(mutationDetected, "the schedule checker missed the mutation")
      }
    }
  }
}

/** Test-only mutant: phase time advances only while some input is active. */
private class TrafficDependentRouterMutant(ports: Int, slotLength: Int) extends Module {
  private val portWidth = math.max(1, log2Ceil(ports))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))
  val io = IO(new Bundle {
    val inputActivity = Input(Bool())
    val phase = Output(UInt(portWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
  })

  val phase = RegInit(0.U(portWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  io.phase := phase
  io.cycleInSlot := cycle

  when(io.inputActivity) {
    when(cycle === (slotLength - 1).U) {
      cycle := 0.U
      phase := Mux(phase === (ports - 1).U, 0.U, phase + 1.U)
    }.otherwise {
      cycle := cycle + 1.U
    }
  }
}
