package predictable

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.log2Ceil
import org.scalatest.funspec.AnyFunSpec

import scala.collection.immutable.Queue
import scala.util.Random

class PredictableFifoSpec extends AnyFunSpec with ChiselSim {
  private case class Inputs(enqValid: Boolean, enqData: Int, deqReady: Boolean)

  private def driveAndCheck(
      dut: PredictableFifo,
      inputs: Inputs,
      model: Queue[Int],
      depth: Int
  ): Queue[Int] = {
    dut.io.enqValid.poke(inputs.enqValid.B)
    dut.io.enqData.poke(inputs.enqData.U)
    dut.io.deqReady.poke(inputs.deqReady.B)

    val expectedEnqReady = model.size < depth
    val expectedDeqValid = model.nonEmpty
    assert(dut.io.enqReady.peek().litToBoolean == expectedEnqReady)
    assert(dut.io.deqValid.peek().litToBoolean == expectedDeqValid)
    assert(dut.io.occupancy.peek().litValue.toInt == model.size)
    if (model.nonEmpty) {
      assert(dut.io.deqData.peek().litValue.toInt == model.head)
    } else {
      assert(dut.io.deqData.peek().litValue.toInt == 0)
    }

    val enqueue = inputs.enqValid && expectedEnqReady
    val dequeue = inputs.deqReady && expectedDeqValid
    val afterDequeue = if (dequeue) model.dequeue._2 else model
    val nextModel = if (enqueue) afterDequeue.enqueue(inputs.enqData) else afterDequeue
    dut.clock.step()
    nextModel
  }

  describe("PredictableFifo") {
    it("preserves order across pointer wraparound") {
      val depth = 3
      simulate(new PredictableFifo(depth, dataWidth = 8)) { dut =>
        var model = Queue.empty[Int]
        val trace = Seq(
          Inputs(true, 10, false), Inputs(true, 11, false),
          Inputs(false, 0, true), Inputs(true, 12, false),
          Inputs(false, 0, true), Inputs(true, 13, false),
          Inputs(false, 0, true), Inputs(false, 0, true)
        )
        trace.foreach(input => model = driveAndCheck(dut, input, model, depth))
        assert(model.isEmpty)
      }
    }

    it("implements the empty and full boundary timing contract") {
      val depth = 2
      simulate(new PredictableFifo(depth, dataWidth = 8)) { dut =>
        var model = Queue.empty[Int]
        model = driveAndCheck(dut, Inputs(true, 21, true), model, depth)
        assert(model == Queue(21), "empty-state enqueue must not bypass")
        model = driveAndCheck(dut, Inputs(true, 22, false), model, depth)
        assert(model.size == depth)
        model = driveAndCheck(dut, Inputs(true, 23, true), model, depth)
        assert(model == Queue(22), "full-state enqueue must be rejected")
        model = driveAndCheck(dut, Inputs(true, 23, false), model, depth)
        assert(model == Queue(22, 23))
      }
    }

    it("matches an independent queue model over randomized traffic") {
      val random = new Random(0xf1f0)

      Seq((2, 400), (3, 400), (5, 600), (8, 600)).foreach {
        case (depth, cycles) =>
          simulate(new PredictableFifo(depth, dataWidth = 16)) { dut =>
            var model = Queue.empty[Int]
            for (_ <- 0 until cycles) {
              val input = Inputs(
                enqValid = random.nextBoolean(),
                enqData = random.nextInt(1 << 16),
                deqReady = random.nextBoolean()
              )
              model = driveAndCheck(dut, input, model, depth)
            }
          }
        }
    }

    it("detects a write-pointer wrap mutation") {
      simulate(new EarlyWrapFifoMutant(depth = 3, dataWidth = 8)) { dut =>
        dut.io.deqReady.poke(false.B)
        Seq(31, 32, 33).foreach { value =>
          dut.io.enqValid.poke(true.B)
          dut.io.enqData.poke(value.U)
          dut.clock.step()
        }
        dut.io.enqValid.poke(false.B)
        dut.io.deqReady.poke(true.B)

        var mutationDetected = false
        Seq(31, 32, 33).foreach { expected =>
          mutationDetected ||= dut.io.deqData.peek().litValue.toInt != expected
          dut.clock.step()
        }
        assert(mutationDetected, "the reference checker missed the mutation")
      }
    }
  }
}

/** Test-only mutant: the write pointer wraps one entry too early. */
private class EarlyWrapFifoMutant(depth: Int, dataWidth: Int) extends Module {
  require(depth >= 3)
  private val pointerWidth = math.max(1, log2Ceil(depth))
  private val countWidth = math.max(1, log2Ceil(depth + 1))

  val io = IO(new Bundle {
    val enqValid = Input(Bool())
    val enqData = Input(UInt(dataWidth.W))
    val deqReady = Input(Bool())
    val deqData = Output(UInt(dataWidth.W))
  })

  val storage = Reg(Vec(depth, UInt(dataWidth.W)))
  val readPointer = RegInit(0.U(pointerWidth.W))
  val writePointer = RegInit(0.U(pointerWidth.W))
  val count = RegInit(0.U(countWidth.W))
  val enqueue = io.enqValid && count < depth.U
  val dequeue = io.deqReady && count =/= 0.U

  io.deqData := Mux(count =/= 0.U, storage(readPointer), 0.U)

  when(enqueue) {
    storage(writePointer) := io.enqData
    writePointer := Mux(writePointer === (depth - 2).U, 0.U, writePointer + 1.U)
  }
  when(dequeue) {
    readPointer := Mux(readPointer === (depth - 1).U, 0.U, readPointer + 1.U)
  }
  when(enqueue =/= dequeue) {
    count := Mux(enqueue, count + 1.U, count - 1.U)
  }
}
