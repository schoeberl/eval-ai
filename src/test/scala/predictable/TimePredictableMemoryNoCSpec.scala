package predictable

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.log2Ceil
import org.scalatest.funspec.AnyFunSpec

import scala.util.Random

class TimePredictableMemoryNoCSpec extends AnyFunSpec with ChiselSim {
  private case class Transaction(destination: Int, address: Int, write: Boolean, data: Int)
  private case class Expected(transaction: Transaction, readData: Int, acceptedAt: Int, seen: Boolean)

  private def driveIdle(dut: TimePredictableMemoryNoC, nodes: Int): Unit = {
    for (initiator <- 0 until nodes) {
      dut.io.requestValid(initiator).poke(false.B)
      dut.io.requestWrite(initiator).poke(false.B)
      dut.io.requestDestination(initiator).poke(0.U)
      dut.io.requestAddress(initiator).poke(0.U)
      dut.io.requestWriteData(initiator).poke(0.U)
      dut.io.responseReady(initiator).poke(false.B)
    }
  }

  private def transact(
      dut: TimePredictableMemoryNoC,
      nodes: Int,
      transaction: Transaction,
      initiator: Int,
      expectedReadData: Int,
      firstCycle: Int,
      latencyBound: Int
  ): Int = {
    var cycle = firstCycle
    dut.io.requestValid(initiator).poke(true.B)
    dut.io.requestWrite(initiator).poke(transaction.write.B)
    dut.io.requestDestination(initiator).poke(transaction.destination.U)
    dut.io.requestAddress(initiator).poke(transaction.address.U)
    dut.io.requestWriteData(initiator).poke(transaction.data.U)

    while (!dut.io.requestReady(initiator).peek().litToBoolean) {
      dut.clock.step()
      cycle += 1
    }
    val acceptedAt = cycle
    dut.clock.step()
    cycle += 1
    dut.io.requestValid(initiator).poke(false.B)

    while (!dut.io.responseValid(initiator).peek().litToBoolean) {
      dut.clock.step()
      cycle += 1
      assert(cycle - acceptedAt <= latencyBound)
    }
    assert(dut.io.responseWrite(initiator).peek().litToBoolean == transaction.write)
    val expectedData = if (transaction.write) 0 else expectedReadData
    assert(dut.io.responseReadData(initiator).peek().litValue.toInt == expectedData)
    assert(cycle - acceptedAt <= latencyBound)

    dut.io.responseReady(initiator).poke(true.B)
    dut.clock.step()
    cycle += 1
    dut.io.responseReady(initiator).poke(false.B)
    assert(!dut.io.responseValid(initiator).peek().litToBoolean)
    cycle
  }

  describe("TimePredictableMemoryNoC") {
    it("serves full-word writes and reads across the NoC") {
      val (nodes, wordsPerBank, slotLength) = (3, 8, 1)
      val latencyBound = nodes * slotLength + 2
      simulate(new TimePredictableMemoryNoC(nodes, wordsPerBank, 16, slotLength)) { dut =>
        driveIdle(dut, nodes)
        var cycle = 0

        cycle = transact(
          dut,
          nodes,
          Transaction(destination = 2, address = 3, write = true, data = 0x5a3c),
          initiator = 0,
          expectedReadData = 0,
          firstCycle = cycle,
          latencyBound = latencyBound
        )
        cycle = transact(
          dut,
          nodes,
          Transaction(destination = 2, address = 3, write = false, data = 0),
          initiator = 1,
          expectedReadData = 0x5a3c,
          firstCycle = cycle,
          latencyBound = latencyBound
        )
        assert(cycle > 0)
      }
    }

    it("executes a full static permutation in parallel") {
      val (nodes, wordsPerBank, slotLength) = (4, 8, 1)
      simulate(new TimePredictableMemoryNoC(nodes, wordsPerBank, 16, slotLength)) { dut =>
        driveIdle(dut, nodes)

        for (initiator <- 0 until nodes) {
          dut.io.requestValid(initiator).poke(true.B)
          dut.io.requestWrite(initiator).poke(true.B)
          dut.io.requestDestination(initiator).poke(((initiator + 1) % nodes).U)
          dut.io.requestAddress(initiator).poke(initiator.U)
          dut.io.requestWriteData(initiator).poke((0x100 + initiator).U)
          assert(dut.io.requestReady(initiator).peek().litToBoolean)
        }
        dut.clock.step()
        for (initiator <- 0 until nodes) {
          dut.io.requestValid(initiator).poke(false.B)
        }

        var observedParallelExecution = false
        for (_ <- 0 until nodes + 2) {
          val executing = (0 until nodes).count { bank =>
            dut.io.bankRequestValid(bank).peek().litToBoolean
          }
          observedParallelExecution ||= executing == nodes
          for (initiator <- 0 until nodes) {
            dut.io.responseReady(initiator).poke(true.B)
          }
          dut.clock.step()
        }
        assert(observedParallelExecution)
        assert((0 until nodes).forall(i => !dut.io.responseValid(i).peek().litToBoolean))

        for (initiator <- 0 until nodes) {
          dut.io.responseReady(initiator).poke(false.B)
          dut.io.requestValid(initiator).poke(true.B)
          dut.io.requestWrite(initiator).poke(false.B)
          dut.io.requestDestination(initiator).poke(((initiator + 1) % nodes).U)
          dut.io.requestAddress(initiator).poke(initiator.U)
          dut.io.requestWriteData(initiator).poke(0.U)
          assert(dut.io.requestReady(initiator).peek().litToBoolean)
        }
        dut.clock.step()
        for (initiator <- 0 until nodes) {
          dut.io.requestValid(initiator).poke(false.B)
        }

        var received = Set.empty[Int]
        for (_ <- 0 until nodes + 3) {
          for (initiator <- 0 until nodes) {
            if (dut.io.responseValid(initiator).peek().litToBoolean) {
              assert(!dut.io.responseWrite(initiator).peek().litToBoolean)
              assert(dut.io.responseReadData(initiator).peek().litValue.toInt == 0x100 + initiator)
              received += initiator
              dut.io.responseReady(initiator).poke(true.B)
            }
          }
          dut.clock.step()
        }
        assert(received == (0 until nodes).toSet)
      }
    }

    it("rejects destinations and local addresses outside the configured memories") {
      val (nodes, wordsPerBank) = (3, 5)
      simulate(new TimePredictableMemoryNoC(nodes, wordsPerBank, 16, slotLength = 1)) { dut =>
        driveIdle(dut, nodes)
        dut.io.requestValid(0).poke(true.B)

        dut.io.requestDestination(0).poke(3.U)
        dut.io.requestAddress(0).poke(0.U)
        assert(!dut.io.requestReady(0).peek().litToBoolean)

        dut.io.requestDestination(0).poke(1.U)
        dut.io.requestAddress(0).poke(5.U)
        assert(!dut.io.requestReady(0).peek().litToBoolean)

        dut.io.requestAddress(0).poke(4.U)
        assert(dut.io.requestReady(0).peek().litToBoolean)
      }
    }

    it("matches a memory model under randomized traffic and response stalls") {
      val (nodes, wordsPerBank, slotLength) = (3, 5, 2)
      val frameLength = nodes * slotLength
      val latencyBound = frameLength + 2
      val random = new Random(0x4e4f43)

      simulate(new TimePredictableMemoryNoC(nodes, wordsPerBank, 16, slotLength)) { dut =>
        driveIdle(dut, nodes)
        val memory = Array.fill(nodes, wordsPerBank)(0)
        val initialized = Array.fill(nodes, wordsPerBank)(false)
        var offers = Vector.fill[Option[Transaction]](nodes)(None)
        var expected = Vector.fill[Option[Expected]](nodes)(None)
        var stalledValue = Vector.fill[Option[(Boolean, BigInt)]](nodes)(None)
        var phase = 0
        var cycleInSlot = 0
        var reads = 0
        var writes = 0

        for (cycle <- 0 until 1200) {
          assert(dut.io.phase.peek().litValue.toInt == phase)
          assert(dut.io.cycleInSlot.peek().litValue.toInt == cycleInSlot)

          offers = Vector.tabulate(nodes) { initiator =>
            offers(initiator).orElse {
              if (expected(initiator).isEmpty && random.nextInt(3) != 0) {
                val destination = random.nextInt(nodes)
                val write = !initialized(destination)(initiator) || random.nextBoolean()
                Some(Transaction(
                  destination = destination,
                  address = initiator,
                  write = write,
                  data = random.nextInt(1 << 16)
                ))
              } else None
            }
          }

          val responseReady = Vector.fill(nodes)(random.nextBoolean())
          for (initiator <- 0 until nodes) {
            offers(initiator) match {
              case Some(tx) =>
                dut.io.requestValid(initiator).poke(true.B)
                dut.io.requestWrite(initiator).poke(tx.write.B)
                dut.io.requestDestination(initiator).poke(tx.destination.U)
                dut.io.requestAddress(initiator).poke(tx.address.U)
                dut.io.requestWriteData(initiator).poke(tx.data.U)
              case None =>
                dut.io.requestValid(initiator).poke(false.B)
                dut.io.requestWrite(initiator).poke(false.B)
                dut.io.requestDestination(initiator).poke(0.U)
                dut.io.requestAddress(initiator).poke(0.U)
                dut.io.requestWriteData(initiator).poke(0.U)
            }
            dut.io.responseReady(initiator).poke(responseReady(initiator).B)

            val valid = dut.io.responseValid(initiator).peek().litToBoolean
            if (valid) {
              val exp = expected(initiator).getOrElse(fail("unexpected response"))
              assert(dut.io.responseWrite(initiator).peek().litToBoolean == exp.transaction.write)
              val observedData = dut.io.responseReadData(initiator).peek().litValue
              val expectedData = if (exp.transaction.write) 0 else exp.readData
              assert(observedData == expectedData)
              if (!exp.seen) {
                assert(cycle - exp.acceptedAt <= latencyBound)
                expected = expected.updated(initiator, Some(exp.copy(seen = true)))
              }
              stalledValue(initiator).foreach { prior =>
                assert(prior == (exp.transaction.write, observedData))
              }
              stalledValue = stalledValue.updated(
                initiator,
                if (responseReady(initiator)) None else Some((exp.transaction.write, observedData))
              )
            } else {
              stalledValue = stalledValue.updated(initiator, None)
            }
          }

          for (initiator <- 0 until nodes) {
            offers(initiator).foreach { tx =>
              if (dut.io.requestReady(initiator).peek().litToBoolean) {
                val readData = memory(tx.destination)(tx.address)
                expected = expected.updated(
                  initiator,
                  Some(Expected(tx, readData, cycle, seen = false))
                )
                if (tx.write) {
                  memory(tx.destination)(tx.address) = tx.data
                  initialized(tx.destination)(tx.address) = true
                  writes += 1
                } else {
                  reads += 1
                }
                offers = offers.updated(initiator, None)
              }
            }
            if (
              dut.io.responseValid(initiator).peek().litToBoolean &&
              responseReady(initiator)
            ) {
              expected = expected.updated(initiator, None)
            }
          }

          dut.clock.step()
          if (cycleInSlot == slotLength - 1) {
            cycleInSlot = 0
            phase = (phase + 1) % nodes
          } else {
            cycleInSlot += 1
          }
        }

        assert(reads > 100)
        assert(writes > 100)
      }
    }

    it("detects a response-dependent schedule mutation") {
      val (nodes, slotLength) = (3, 2)
      simulate(new ResponseDependentNoCScheduleMutant(nodes, slotLength)) { dut =>
        var phase = 0
        var cycleInSlot = 0
        var mutationDetected = false
        for (cycle <- 0 until 12) {
          dut.io.responseStalled.poke((cycle >= 3).B)
          mutationDetected ||= dut.io.phase.peek().litValue.toInt != phase
          mutationDetected ||= dut.io.cycleInSlot.peek().litValue.toInt != cycleInSlot
          dut.clock.step()
          if (cycleInSlot == slotLength - 1) {
            cycleInSlot = 0
            phase = (phase + 1) % nodes
          } else {
            cycleInSlot += 1
          }
        }
        assert(mutationDetected, "the schedule checker missed response-dependent timing")
      }
    }
  }
}

/** Test-only mutant: response backpressure incorrectly stops global time. */
private class ResponseDependentNoCScheduleMutant(nodes: Int, slotLength: Int) extends Module {
  private val nodeWidth = math.max(1, log2Ceil(nodes))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))
  val io = IO(new Bundle {
    val responseStalled = Input(Bool())
    val phase = Output(UInt(nodeWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
  })

  val phase = RegInit(0.U(nodeWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  io.phase := phase
  io.cycleInSlot := cycle

  when(!io.responseStalled) {
    when(cycle === (slotLength - 1).U) {
      cycle := 0.U
      phase := Mux(phase === (nodes - 1).U, 0.U, phase + 1.U)
    }.otherwise {
      cycle := cycle + 1.U
    }
  }
}
