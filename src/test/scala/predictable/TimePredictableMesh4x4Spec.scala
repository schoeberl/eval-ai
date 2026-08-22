package predictable

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.log2Ceil
import org.scalatest.funspec.AnyFunSpec

import scala.collection.mutable
import scala.util.Random

class TimePredictableMesh4x4Spec extends AnyFunSpec with ChiselSim {
  private val processors = 12
  private case class Operation(memory: Int, address: Int, write: Boolean, data: Int = 0)
  private case class Expected(operation: Operation, readData: Int, acceptedAt: Int, seen: Boolean)

  private def driveIdle(dut: TimePredictableMesh4x4): Unit = {
    for (processor <- 0 until processors) {
      dut.io.requestValid(processor).poke(false.B)
      dut.io.requestWrite(processor).poke(false.B)
      dut.io.requestMemory(processor).poke(0.U)
      dut.io.requestAddress(processor).poke(0.U)
      dut.io.requestWriteData(processor).poke(0.U)
      dut.io.responseReady(processor).poke(false.B)
    }
  }

  private def transact(
      dut: TimePredictableMesh4x4,
      processor: Int,
      operation: Operation,
      expectedReadData: Int,
      firstCycle: Int,
      latencyBound: Int
  ): (Int, Int) = {
    var cycle = firstCycle
    dut.io.requestValid(processor).poke(true.B)
    dut.io.requestWrite(processor).poke(operation.write.B)
    dut.io.requestMemory(processor).poke(operation.memory.U)
    dut.io.requestAddress(processor).poke(operation.address.U)
    dut.io.requestWriteData(processor).poke(operation.data.U)
    while (!dut.io.requestReady(processor).peek().litToBoolean) {
      dut.clock.step()
      cycle += 1
    }
    val acceptedAt = cycle
    dut.clock.step()
    cycle += 1
    dut.io.requestValid(processor).poke(false.B)

    while (!dut.io.responseValid(processor).peek().litToBoolean) {
      dut.clock.step()
      cycle += 1
      assert(cycle - acceptedAt <= latencyBound)
    }
    assert(dut.io.responseWrite(processor).peek().litToBoolean == operation.write)
    assert(dut.io.responseReadData(processor).peek().litValue.toInt ==
      (if (operation.write) 0 else expectedReadData))
    val latency = cycle - acceptedAt
    assert(latency <= latencyBound)
    dut.io.responseReady(processor).poke(true.B)
    dut.clock.step()
    cycle += 1
    dut.io.responseReady(processor).poke(false.B)
    (cycle, latency)
  }

  describe("TimePredictableMesh4x4") {
    it("constructs one conflict-free circuit per processor/memory pair") {
      assert(StaticMeshSchedule.MaximumDistance == 5)
      assert(StaticMeshSchedule.ResourceCongestionLowerBound == 12)
      assert(StaticMeshSchedule.MinimumFrameLength == 12)
      assertThrows[IllegalArgumentException](
        StaticMeshSchedule.build(StaticMeshSchedule.MinimumFrameLength - 1)
      )

      val schedule = StaticMeshSchedule.build(StaticMeshSchedule.MinimumFrameLength)
      assert(schedule.flows.size == 48)
      assert(schedule.maximumDistance == 5)
      assert(schedule.maximumInjectionToResponseLatency == 14)
      assert(schedule.acceptedRequestBound == 26)
      assert(schedule.actions.groupBy(a => (a.phase, a.tile, a.output)).forall(_._2.size == 1))
      assert(schedule.actions.groupBy(a => (a.phase, a.tile, a.input)).forall(_._2.size == 1))
      assert(schedule.flows.groupBy(_.processor).forall(_._2.map(_.launchPhase).distinct.size == 4))
      info("minimum-frame launch phases=" +
        schedule.launchPhase.map(_.mkString("[", ",", "]")).mkString(" "))
    }

    it("constructs conflict-free schedules across the frame-length design space") {
      for (frameLength <- StaticMeshSchedule.MinimumFrameLength to 24) {
        val schedule = StaticMeshSchedule.build(frameLength)
        val actionsPerPhase = schedule.actions.groupBy(_.phase).view.mapValues(_.size).toMap
        assert(schedule.flows.size == 48)
        assert(schedule.acceptedRequestBound == frameLength + 14)
        assert(schedule.actions.groupBy(a => (a.phase, a.tile, a.output)).forall(_._2.size == 1))
        assert(schedule.actions.groupBy(a => (a.phase, a.tile, a.input)).forall(_._2.size == 1))
        info(
          s"frame=$frameLength bound=${schedule.acceptedRequestBound} " +
            s"actions=${schedule.actions.size} peak-actions=${actionsPerPhase.values.max}"
        )
        if (Set(12, 14, 16).contains(frameLength)) {
          info(s"frame=$frameLength action-profile=" +
            (0 until frameLength).map(phase => actionsPerPhase.getOrElse(phase, 0)).mkString("/"))
        }
      }
    }

    it("serves the maximum-distance processor-to-memory route within the bound") {
      val frameLength = 16
      val latencyBound = frameLength + 14
      simulate(new TimePredictableMesh4x4(wordsPerMemory = 16, dataWidth = 32, frameLength)) { dut =>
        driveIdle(dut)
        var cycle = 0
        val write = transact(
          dut,
          processor = 0,
          Operation(memory = 3, address = 7, write = true, data = 0x13579bdf),
          expectedReadData = 0,
          firstCycle = cycle,
          latencyBound
        )
        cycle = write._1
        val read = transact(
          dut,
          processor = 0,
          Operation(memory = 3, address = 7, write = false),
          expectedReadData = 0x13579bdf,
          firstCycle = cycle,
          latencyBound
        )
        assert(write._2 <= latencyBound)
        assert(read._2 <= latencyBound)
        info(s"maximum-distance write/read latencies were ${write._2}/${read._2} cycles")
      }
    }

    it("carries transactions concurrently on non-conflicting links") {
      simulate(new TimePredictableMesh4x4(wordsPerMemory = 16, dataWidth = 32, frameLength = 16)) { dut =>
        driveIdle(dut)
        for (processor <- 0 until processors) {
          dut.io.requestValid(processor).poke(true.B)
          dut.io.requestWrite(processor).poke(true.B)
          dut.io.requestMemory(processor).poke((processor % 4).U)
          dut.io.requestAddress(processor).poke(processor.U)
          dut.io.requestWriteData(processor).poke((0x1000 + processor).U)
          dut.io.responseReady(processor).poke(true.B)
          assert(dut.io.requestReady(processor).peek().litToBoolean)
        }
        dut.clock.step()
        for (processor <- 0 until processors) dut.io.requestValid(processor).poke(false.B)

        var maximumPackets = 0
        var maximumActiveLinks = 0
        var responses = Set.empty[Int]
        for (_ <- 0 until 80) {
          maximumPackets = maximumPackets.max(dut.io.networkPackets.peek().litValue.toInt)
          maximumActiveLinks = maximumActiveLinks.max(dut.io.activeLinks.peek().litValue.toInt)
          for (processor <- 0 until processors) {
            if (dut.io.responseValid(processor).peek().litToBoolean) responses += processor
          }
          dut.clock.step()
        }
        assert(responses == (0 until processors).toSet)
        assert(maximumPackets >= 2, "the distributed schedule never overlapped packets")
        assert(maximumActiveLinks >= 2, "the distributed schedule never used links concurrently")
        info(s"observed $maximumPackets simultaneous packets and $maximumActiveLinks active links")
      }
    }

    it("rejects local addresses outside the configured memories") {
      simulate(new TimePredictableMesh4x4(wordsPerMemory = 12, dataWidth = 16)) { dut =>
        driveIdle(dut)
        dut.io.requestValid(4).poke(true.B)
        dut.io.requestMemory(4).poke(2.U)
        dut.io.requestAddress(4).poke(12.U)
        assert(!dut.io.requestReady(4).peek().litToBoolean)
        dut.io.requestAddress(4).poke(11.U)
        assert(dut.io.requestReady(4).peek().litToBoolean)
      }
    }

    it("matches a memory oracle under randomized traffic and response stalls") {
      val words = 16
      val frameLength = sys.props.get("meshFrameLength").map(_.toInt)
        .getOrElse(StaticMeshSchedule.MinimumFrameLength)
      val random = new Random(0x4d455348)
      val distanceByFlow = StaticMeshSchedule.build(frameLength).flows
        .map(flow => (flow.processor, flow.memory) -> flow.distance)
        .toMap
      simulate(new TimePredictableMesh4x4(words, dataWidth = 32, frameLength)) { dut =>
        driveIdle(dut)
        val memory = Array.fill(4, words)(0)
        val initialized = Array.fill(4, words)(false)
        var offers = Vector.fill[Option[Operation]](processors)(None)
        var expected = Vector.fill[Option[Expected]](processors)(None)
        var stalled = Vector.fill[Option[(Boolean, BigInt)]](processors)(None)
        var expectedPhase = 0
        var reads = 0
        var writes = 0
        var maximumPackets = 0
        var maximumActiveLinks = 0
        val latenciesByDistance = Array.fill(6)(mutable.ArrayBuffer.empty[Int])

        for (cycle <- 0 until 5200) {
          assert(dut.io.phase.peek().litValue.toInt == expectedPhase)
          maximumPackets = maximumPackets.max(dut.io.networkPackets.peek().litValue.toInt)
          maximumActiveLinks = maximumActiveLinks.max(dut.io.activeLinks.peek().litValue.toInt)
          offers = Vector.tabulate(processors) { processor =>
            offers(processor).orElse {
              if (expected(processor).isEmpty && random.nextInt(4) != 0) {
                val memoryId = random.nextInt(4)
                val address = processor
                val write = !initialized(memoryId)(address) || random.nextBoolean()
                Some(Operation(memoryId, address, write, random.nextInt()))
              } else None
            }
          }

          val ready = Vector.fill(processors)(random.nextBoolean())
          for (processor <- 0 until processors) {
            offers(processor) match {
              case Some(op) =>
                dut.io.requestValid(processor).poke(true.B)
                dut.io.requestWrite(processor).poke(op.write.B)
                dut.io.requestMemory(processor).poke(op.memory.U)
                dut.io.requestAddress(processor).poke(op.address.U)
                dut.io.requestWriteData(processor).poke((op.data & 0xffffffffL).U)
              case None =>
                dut.io.requestValid(processor).poke(false.B)
            }
            dut.io.responseReady(processor).poke(ready(processor).B)

            val valid = dut.io.responseValid(processor).peek().litToBoolean
            if (valid) {
              val exp = expected(processor).getOrElse(fail("unexpected mesh response"))
              val write = dut.io.responseWrite(processor).peek().litToBoolean
              val data = dut.io.responseReadData(processor).peek().litValue
              assert(write == exp.operation.write)
              assert(data == (if (write) 0 else exp.readData & 0xffffffffL))
              if (!exp.seen) {
                val latency = cycle - exp.acceptedAt
                val distance = distanceByFlow(processor -> exp.operation.memory)
                val distanceSpecificBound = frameLength + 2 * distance + 4
                assert(latency <= distanceSpecificBound)
                latenciesByDistance(distance) += latency
                expected = expected.updated(processor, Some(exp.copy(seen = true)))
              }
              stalled(processor).foreach(prior => assert(prior == (write, data)))
              stalled = stalled.updated(processor, if (ready(processor)) None else Some((write, data)))
            } else {
              stalled = stalled.updated(processor, None)
            }
          }

          for (processor <- 0 until processors) {
            offers(processor).foreach { op =>
              if (dut.io.requestReady(processor).peek().litToBoolean) {
                expected = expected.updated(
                  processor,
                  Some(Expected(op, memory(op.memory)(op.address), cycle, seen = false))
                )
                if (op.write) {
                  memory(op.memory)(op.address) = op.data
                  initialized(op.memory)(op.address) = true
                  writes += 1
                } else reads += 1
                offers = offers.updated(processor, None)
              }
            }
            if (dut.io.responseValid(processor).peek().litToBoolean && ready(processor)) {
              expected = expected.updated(processor, None)
            }
          }

          dut.clock.step()
          expectedPhase = (expectedPhase + 1) % frameLength
        }
        assert(reads > 100)
        assert(writes > 100)
        for (distance <- 1 to 5) {
          val samples = latenciesByDistance(distance).sorted
          assert(samples.nonEmpty)
          def percentile(probability: Double): Int = {
            val index = math.ceil(probability * samples.size).toInt - 1
            samples(math.max(0, index))
          }
          info(
            s"mesh latency distance=$distance samples=${samples.size} " +
              s"min=${samples.head} p50=${percentile(0.50)} " +
              s"p95=${percentile(0.95)} max=${samples.last} " +
              s"bound=${frameLength + 2 * distance + 4}"
          )
        }
        info(
          s"randomized mesh completed $reads reads and $writes writes; " +
            s"maximum concurrency was $maximumPackets packets/$maximumActiveLinks links"
        )
      }
    }

    it("detects a traffic-dependent schedule mutation") {
      val frameLength = 16
      simulate(new TrafficDependentMeshScheduleMutant(frameLength)) { dut =>
        var expectedPhase = 0
        var detected = false
        for (cycle <- 0 until 40) {
          dut.io.networkActive.poke((cycle >= 7 && cycle < 13).B)
          detected ||= dut.io.phase.peek().litValue.toInt != expectedPhase
          dut.clock.step()
          expectedPhase = (expectedPhase + 1) % frameLength
        }
        assert(detected, "schedule checker missed a traffic-dependent clock mutation")
      }
    }
  }
}

class MeshDotProductApplicationSpec extends AnyFunSpec with ChiselSim {
  private val processors = 12
  private case class Operation(memory: Int, address: Int, write: Boolean, data: Int = 0)

  private def driveIdle(dut: TimePredictableMesh4x4): Unit = {
    for (processor <- 0 until processors) {
      dut.io.requestValid(processor).poke(false.B)
      dut.io.requestWrite(processor).poke(false.B)
      dut.io.requestMemory(processor).poke(0.U)
      dut.io.requestAddress(processor).poke(0.U)
      dut.io.requestWriteData(processor).poke(0.U)
      dut.io.responseReady(processor).poke(true.B)
    }
  }

  private def runPhase(
      dut: TimePredictableMesh4x4,
      operations: Vector[Seq[Operation]],
      onResponse: (Int, Operation, Int) => Unit
  ): Int = {
    val queues = operations.map(ops => mutable.Queue.from(ops))
    val inFlight = Array.fill[Option[Operation]](processors)(None)
    var cycles = 0
    while (queues.exists(_.nonEmpty) || inFlight.exists(_.nonEmpty)) {
      require(cycles < 10000, "application phase did not complete")
      for (processor <- 0 until processors) {
        val offer = if (inFlight(processor).isEmpty) queues(processor).headOption else None
        dut.io.requestValid(processor).poke(offer.nonEmpty.B)
        offer.foreach { op =>
          dut.io.requestWrite(processor).poke(op.write.B)
          dut.io.requestMemory(processor).poke(op.memory.U)
          dut.io.requestAddress(processor).poke(op.address.U)
          dut.io.requestWriteData(processor).poke(op.data.U)
          if (dut.io.requestReady(processor).peek().litToBoolean) {
            inFlight(processor) = Some(queues(processor).dequeue())
          }
        }
        if (dut.io.responseValid(processor).peek().litToBoolean) {
          val op = inFlight(processor).getOrElse(fail("application received an unexpected response"))
          assert(dut.io.responseWrite(processor).peek().litToBoolean == op.write)
          val data = dut.io.responseReadData(processor).peek().litValue.toInt
          onResponse(processor, op, data)
          inFlight(processor) = None
        }
      }
      dut.clock.step()
      cycles += 1
    }
    for (processor <- 0 until processors) dut.io.requestValid(processor).poke(false.B)
    cycles
  }

  describe("distributed dot-product application") {
    it("uses all processors and memories and stores the correct final sum") {
      val frameLength = sys.props.get("meshFrameLength").map(_.toInt)
        .getOrElse(StaticMeshSchedule.MinimumFrameLength)
      simulate(new TimePredictableMesh4x4(wordsPerMemory = 16, dataWidth = 32, frameLength)) { dut =>
        driveIdle(dut)
        val products = Vector.tabulate(processors) { i => (i + 1) * (12 - i) }
        var totalCycles = 0
        val phaseCycles = mutable.ArrayBuffer.empty[Int]

        val scatter = Vector.tabulate(processors) { processor =>
          Seq(Operation(processor % 4, processor / 4, write = true, products(processor)))
        }
        phaseCycles += runPhase(dut, scatter, (_, _, _) => ())
        totalCycles += phaseCycles.last

        val partial = Array.fill(4)(0)
        val gather = Vector.tabulate(processors) { processor =>
          if (processor < 4) (0 until 3).map(address => Operation(processor, address, write = false))
          else Seq.empty
        }
        phaseCycles += runPhase(dut, gather, (processor, _, data) => partial(processor) += data)
        totalCycles += phaseCycles.last
        assert(partial.toVector == Vector(88, 94, 94, 88))

        val publishPartial = Vector.tabulate(processors) { processor =>
          if (processor < 4) Seq(Operation(processor, 3, write = true, partial(processor)))
          else Seq.empty
        }
        phaseCycles += runPhase(dut, publishPartial, (_, _, _) => ())
        totalCycles += phaseCycles.last

        var finalSum = 0
        val reduce = Vector.tabulate(processors) { processor =>
          if (processor == 0) (0 until 4).map(memory => Operation(memory, 3, write = false))
          else Seq.empty
        }
        phaseCycles += runPhase(dut, reduce, (_, _, data) => finalSum += data)
        totalCycles += phaseCycles.last
        assert(finalSum == 364)

        val publishResult = Vector.tabulate(processors) { processor =>
          if (processor == 0) Seq(Operation(0, 4, write = true, finalSum)) else Seq.empty
        }
        phaseCycles += runPhase(dut, publishResult, (_, _, _) => ())
        totalCycles += phaseCycles.last

        var checkedResult = -1
        val check = Vector.tabulate(processors) { processor =>
          if (processor == 11) Seq(Operation(0, 4, write = false)) else Seq.empty
        }
        phaseCycles += runPhase(dut, check, (_, _, data) => checkedResult = data)
        totalCycles += phaseCycles.last
        assert(checkedResult == 364)
        info(
          s"dot-product frame=$frameLength completed in $totalCycles cycles " +
            s"(phases ${phaseCycles.mkString("/")}) with result $checkedResult"
        )
      }
    }
  }
}

/** Test-only mutant: network activity incorrectly freezes the shared phase. */
private class TrafficDependentMeshScheduleMutant(frameLength: Int) extends Module {
  private val phaseWidth = math.max(1, log2Ceil(frameLength))
  val io = IO(new Bundle {
    val networkActive = Input(Bool())
    val phase = Output(UInt(phaseWidth.W))
  })
  val phase = RegInit(0.U(phaseWidth.W))
  io.phase := phase
  when(!io.networkActive) {
    phase := Mux(phase === (frameLength - 1).U, 0.U, phase + 1.U)
  }
}
