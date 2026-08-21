package predictable

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.log2Ceil
import org.scalatest.funspec.AnyFunSpec

import scala.collection.immutable.Queue
import scala.util.Random

class StaticQueuedCrossbarSpec extends AnyFunSpec with ChiselSim {
  private case class Flit(destination: Int, data: Int)
  private case class Input(valid: Boolean, destination: Int, data: Int)
  private case class Model(
      queues: Vector[Queue[Flit]],
      phase: Int = 0,
      cycleInSlot: Int = 0
  )

  private def emptyModel(ports: Int): Model =
    Model(Vector.fill(ports)(Queue.empty[Flit]))

  private def nextSchedule(model: Model, ports: Int, slotLength: Int): Model = {
    if (model.cycleInSlot == slotLength - 1) {
      model.copy(phase = (model.phase + 1) % ports, cycleInSlot = 0)
    } else {
      model.copy(cycleInSlot = model.cycleInSlot + 1)
    }
  }

  private def driveAndCheck(
      dut: StaticQueuedCrossbar,
      inputs: Seq[Input],
      model: Model,
      ports: Int,
      depth: Int,
      slotLength: Int
  ): Model = {
    for (input <- 0 until ports) {
      dut.io.enqValid(input).poke(inputs(input).valid.B)
      dut.io.enqDestination(input).poke(inputs(input).destination.U)
      dut.io.enqData(input).poke(inputs(input).data.U)
      assert(dut.io.enqReady(input).peek().litToBoolean == (model.queues(input).size < depth))
      assert(dut.io.occupancy(input).peek().litValue.toInt == model.queues(input).size)
    }
    assert(dut.io.phase.peek().litValue.toInt == model.phase)
    assert(dut.io.cycleInSlot.peek().litValue.toInt == model.cycleInSlot)

    for (output <- 0 until ports) {
      val source = (output - model.phase + ports) % ports
      val expectedValid = model.queues(source).headOption.exists(_.destination == output)
      assert(dut.io.outSource(output).peek().litValue.toInt == source)
      assert(dut.io.outValid(output).peek().litToBoolean == expectedValid)
      val expectedData = if (expectedValid) model.queues(source).head.data else 0
      assert(dut.io.outData(output).peek().litValue.toInt == expectedData)
    }

    val nextQueues = Vector.tabulate(ports) { input =>
      val scheduledOutput = (input + model.phase) % ports
      val departs = model.queues(input).headOption.exists(_.destination == scheduledOutput)
      val afterDeparture = if (departs) model.queues(input).dequeue._2 else model.queues(input)
      val accepted = inputs(input).valid && model.queues(input).size < depth
      if (accepted) {
        afterDeparture.enqueue(Flit(inputs(input).destination, inputs(input).data))
      } else {
        afterDeparture
      }
    }

    dut.clock.step()
    nextSchedule(model.copy(queues = nextQueues), ports, slotLength)
  }

  describe("StaticQueuedCrossbar") {
    it("delivers head flits only in their destination phase") {
      val (ports, depth, slotLength) = (3, 3, 1)
      simulate(new StaticQueuedCrossbar(ports, depth, 8, slotLength)) { dut =>
        var model = emptyModel(ports)
        for (cycle <- 0 until 12) {
          val inputs = (0 until ports).map { input =>
            Input(cycle < 3, (input + 2) % ports, 10 * input + cycle)
          }
          model = driveAndCheck(dut, inputs, model, ports, depth, slotLength)
        }
        assert(model.queues.forall(_.isEmpty))
      }
    }

    it("exposes deliberate head-of-line blocking without shifting the schedule") {
      val (ports, depth, slotLength) = (3, 3, 1)
      simulate(new StaticQueuedCrossbar(ports, depth, 8, slotLength)) { dut =>
        var model = emptyModel(ports)
        for (cycle <- 0 until 9) {
          val inputZero = cycle match {
            case 0 => Input(true, 2, 51)
            case 1 => Input(true, 0, 52)
            case _ => Input(false, 0, 0)
          }
          val inputs = inputZero +: Seq.fill(ports - 1)(Input(false, 0, 0))
          model = driveAndCheck(dut, inputs, model, ports, depth, slotLength)
        }
        assert(model.queues.forall(_.isEmpty))
      }
    }

    it("matches independent queues over randomized traffic") {
      val random = new Random(0xc2055)

      Seq((2, 2, 1, 300), (3, 3, 1, 400), (4, 4, 2, 800)).foreach {
        case (ports, depth, slotLength, cycles) =>
          simulate(new StaticQueuedCrossbar(ports, depth, 16, slotLength)) { dut =>
            var model = emptyModel(ports)
            for (_ <- 0 until cycles) {
              val inputs = Seq.fill(ports) {
                Input(
                  valid = random.nextBoolean(),
                  destination = random.nextInt(ports),
                  data = random.nextInt(1 << 16)
                )
              }
              model = driveAndCheck(dut, inputs, model, ports, depth, slotLength)
            }
          }
        }
    }

    it("keeps accepted-flit latency within depth times frame length") {
      val (ports, depth, slotLength) = (4, 4, 1)
      val frameLength = ports * slotLength
      simulate(new StaticQueuedCrossbar(ports, depth, 16, slotLength)) { dut =>
        var queues = Vector.fill(ports)(Queue.empty[(Flit, Int)])
        var nextData = Vector.tabulate(ports)(input => 1000 * input + 1)
        var maximumLatency = 0

        for (cycle <- 0 until 120) {
          val phase = cycle % ports
          val offers = Vector.tabulate(ports) { input =>
            val data = nextData(input)
            Flit(destination = (input + data) % ports, data = data)
          }

          for (input <- 0 until ports) {
            dut.io.enqValid(input).poke(true.B)
            dut.io.enqDestination(input).poke(offers(input).destination.U)
            dut.io.enqData(input).poke(offers(input).data.U)
          }

          val departures = Vector.tabulate(ports) { input =>
            val scheduledOutput = (input + phase) % ports
            queues(input).headOption.exists(_._1.destination == scheduledOutput)
          }
          for (output <- 0 until ports) {
            val source = (output - phase + ports) % ports
            assert(dut.io.outValid(output).peek().litToBoolean == departures(source))
            if (departures(source)) {
              val (flit, acceptedAt) = queues(source).head
              assert(dut.io.outData(output).peek().litValue.toInt == flit.data)
              val latency = cycle - acceptedAt
              maximumLatency = math.max(maximumLatency, latency)
              assert(latency <= depth * frameLength)
            }
          }

          queues = Vector.tabulate(ports) { input =>
            val afterDeparture = if (departures(input)) queues(input).dequeue._2 else queues(input)
            if (dut.io.enqReady(input).peek().litToBoolean) {
              nextData = nextData.updated(input, nextData(input) + 1)
              afterDeparture.enqueue((offers(input), cycle))
            } else {
              afterDeparture
            }
          }
          dut.clock.step()
        }

        assert(maximumLatency > 0)
        assert(maximumLatency <= depth * frameLength)
      }
    }

    it("detects a queue-dependent schedule mutation") {
      val (ports, slotLength) = (3, 2)
      simulate(new QueueDependentCrossbarMutant(ports, slotLength)) { dut =>
        var phase = 0
        var cycleInSlot = 0
        var mutationDetected = false
        for (cycle <- 0 until 10) {
          dut.io.anyQueued.poke((cycle >= 3).B)
          mutationDetected ||= dut.io.phase.peek().litValue.toInt != phase
          mutationDetected ||= dut.io.cycleInSlot.peek().litValue.toInt != cycleInSlot
          dut.clock.step()
          if (cycleInSlot == slotLength - 1) {
            phase = (phase + 1) % ports
            cycleInSlot = 0
          } else {
            cycleInSlot += 1
          }
        }
        assert(mutationDetected, "the schedule checker missed the mutation")
      }
    }
  }
}

/** Test-only mutant: schedule time advances only while a queue is nonempty. */
private class QueueDependentCrossbarMutant(ports: Int, slotLength: Int) extends Module {
  private val portWidth = math.max(1, log2Ceil(ports))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))
  val io = IO(new Bundle {
    val anyQueued = Input(Bool())
    val phase = Output(UInt(portWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
  })

  val phase = RegInit(0.U(portWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  io.phase := phase
  io.cycleInSlot := cycle

  when(io.anyQueued) {
    when(cycle === (slotLength - 1).U) {
      cycle := 0.U
      phase := Mux(phase === (ports - 1).U, 0.U, phase + 1.U)
    }.otherwise {
      cycle := cycle + 1.U
    }
  }
}
