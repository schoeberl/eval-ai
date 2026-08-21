package predictable

import chisel3._
import chisel3.util.{MuxLookup, PopCount, log2Ceil}

/** A statically scheduled request/response NoC connecting initiators to
  * independent, word-addressed memory banks.
  *
  * Each initiator may have one transaction outstanding. Requests wait in a
  * private holding register until the cyclic permutation connects the
  * initiator to the selected bank. A bank completes one full-word read or
  * write in one cycle. The response follows the inverse permutation and is
  * held at the initiator until accepted.
  */
class TimePredictableMemoryNoC(
    val nodes: Int,
    val wordsPerBank: Int,
    val dataWidth: Int,
    val slotLength: Int
) extends Module {
  require(nodes >= 2, "nodes must be at least two")
  require(wordsPerBank >= 2, "wordsPerBank must be at least two")
  require(dataWidth >= 1, "dataWidth must be positive")
  require(slotLength >= 1, "slotLength must be positive")

  private val nodeWidth = math.max(1, log2Ceil(nodes))
  private val addressWidth = math.max(1, log2Ceil(wordsPerBank))
  private val cycleWidth = math.max(1, log2Ceil(slotLength))

  val io = IO(new Bundle {
    val requestValid = Input(Vec(nodes, Bool()))
    val requestReady = Output(Vec(nodes, Bool()))
    val requestWrite = Input(Vec(nodes, Bool()))
    val requestDestination = Input(Vec(nodes, UInt(nodeWidth.W)))
    val requestAddress = Input(Vec(nodes, UInt(addressWidth.W)))
    val requestWriteData = Input(Vec(nodes, UInt(dataWidth.W)))

    val responseValid = Output(Vec(nodes, Bool()))
    val responseReady = Input(Vec(nodes, Bool()))
    val responseWrite = Output(Vec(nodes, Bool()))
    val responseReadData = Output(Vec(nodes, UInt(dataWidth.W)))

    val phase = Output(UInt(nodeWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
    val bankRequestValid = Output(Vec(nodes, Bool()))
  })

  val phase = RegInit(0.U(nodeWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  val delayedRequestPhase = RegNext(phase, 0.U)

  val requestPending = RegInit(VecInit(Seq.fill(nodes)(false.B)))
  val pendingWrite = Reg(Vec(nodes, Bool()))
  val pendingDestination = Reg(Vec(nodes, UInt(nodeWidth.W)))
  val pendingAddress = Reg(Vec(nodes, UInt(addressWidth.W)))
  val pendingWriteData = Reg(Vec(nodes, UInt(dataWidth.W)))
  val waitingForResponse = RegInit(VecInit(Seq.fill(nodes)(false.B)))

  val heldResponseValid = RegInit(VecInit(Seq.fill(nodes)(false.B)))
  val heldResponseWrite = Reg(Vec(nodes, Bool()))
  val heldResponseData = Reg(Vec(nodes, UInt(dataWidth.W)))

  val memories = Seq.fill(nodes)(SyncReadMem(wordsPerBank, UInt(dataWidth.W)))
  val bankResponseValid = RegInit(VecInit(Seq.fill(nodes)(false.B)))
  val bankResponseWrite = Reg(Vec(nodes, Bool()))
  val bankResponseData = Wire(Vec(nodes, UInt(dataWidth.W)))

  val bankRequestValid = Wire(Vec(nodes, Bool()))
  val bankRequestWrite = Wire(Vec(nodes, Bool()))
  val bankRequestAddress = Wire(Vec(nodes, UInt(addressWidth.W)))
  val bankRequestWriteData = Wire(Vec(nodes, UInt(dataWidth.W)))

  io.phase := phase
  io.cycleInSlot := cycle
  io.bankRequestValid := bankRequestValid

  for (initiator <- 0 until nodes) {
    val destinationIsValid = io.requestDestination(initiator) < nodes.U
    val addressIsValid = io.requestAddress(initiator) < wordsPerBank.U
    io.requestReady(initiator) :=
      !requestPending(initiator) &&
        !waitingForResponse(initiator) &&
        !heldResponseValid(initiator) &&
        destinationIsValid && addressIsValid

    when(io.requestValid(initiator) && io.requestReady(initiator)) {
      requestPending(initiator) := true.B
      pendingWrite(initiator) := io.requestWrite(initiator)
      pendingDestination(initiator) := io.requestDestination(initiator)
      pendingAddress(initiator) := io.requestAddress(initiator)
      pendingWriteData(initiator) := io.requestWriteData(initiator)
    }

    io.responseValid(initiator) := heldResponseValid(initiator)
    io.responseWrite(initiator) := heldResponseWrite(initiator)
    io.responseReadData(initiator) := Mux(
      heldResponseValid(initiator),
      heldResponseData(initiator),
      0.U
    )

    when(heldResponseValid(initiator) && io.responseReady(initiator)) {
      heldResponseValid(initiator) := false.B
    }
  }

  for (bank <- 0 until nodes) {
    val sourcesByPhase = (0 until nodes).map { schedulePhase =>
      schedulePhase -> ((bank - schedulePhase + nodes) % nodes)
    }
    bankRequestValid(bank) := MuxLookup(phase, false.B)(sourcesByPhase.map {
      case (schedulePhase, source) =>
        schedulePhase.U ->
          (requestPending(source) && pendingDestination(source) === bank.U)
    })
    bankRequestWrite(bank) := MuxLookup(phase, false.B)(sourcesByPhase.map {
      case (schedulePhase, source) => schedulePhase.U -> pendingWrite(source)
    })
    bankRequestAddress(bank) := MuxLookup(phase, 0.U)(sourcesByPhase.map {
      case (schedulePhase, source) => schedulePhase.U -> pendingAddress(source)
    })
    bankRequestWriteData(bank) := MuxLookup(phase, 0.U)(sourcesByPhase.map {
      case (schedulePhase, source) => schedulePhase.U -> pendingWriteData(source)
    })

    val readData = memories(bank).read(
      bankRequestAddress(bank),
      bankRequestValid(bank) && !bankRequestWrite(bank)
    )
    bankResponseData(bank) := Mux(bankResponseWrite(bank), 0.U, readData)

    bankResponseValid(bank) := bankRequestValid(bank)
    when(bankRequestValid(bank)) {
      bankResponseWrite(bank) := bankRequestWrite(bank)
      when(bankRequestWrite(bank)) {
        memories(bank).write(bankRequestAddress(bank), bankRequestWriteData(bank))
      }
      for ((schedulePhase, source) <- sourcesByPhase) {
        when(phase === schedulePhase.U) {
          requestPending(source) := false.B
          waitingForResponse(source) := true.B
        }
      }
    }
  }

  // A request sent by initiator i in phase p reaches bank (i + p) mod N.
  // One cycle later the delayed phase therefore defines the inverse response
  // permutation without inspecting traffic or packet destinations.
  for (initiator <- 0 until nodes) {
    val banksByPhase = (0 until nodes).map { schedulePhase =>
      schedulePhase -> ((initiator + schedulePhase) % nodes)
    }
    val returningValid = MuxLookup(delayedRequestPhase, false.B)(banksByPhase.map {
      case (schedulePhase, bank) => schedulePhase.U -> bankResponseValid(bank)
    })
    val returningWrite = MuxLookup(delayedRequestPhase, false.B)(banksByPhase.map {
      case (schedulePhase, bank) => schedulePhase.U -> bankResponseWrite(bank)
    })
    val returningData = MuxLookup(delayedRequestPhase, 0.U)(banksByPhase.map {
      case (schedulePhase, bank) => schedulePhase.U -> bankResponseData(bank)
    })

    when(returningValid) {
      assert(waitingForResponse(initiator), "response arrived without an outstanding request")
      assert(!heldResponseValid(initiator), "response holding register overflowed")
      heldResponseValid(initiator) := true.B
      heldResponseWrite(initiator) := returningWrite
      heldResponseData(initiator) := returningData
      waitingForResponse(initiator) := false.B
    }
  }

  when(cycle === (slotLength - 1).U) {
    cycle := 0.U
    phase := Mux(phase === (nodes - 1).U, 0.U, phase + 1.U)
  }.otherwise {
    cycle := cycle + 1.U
  }

  when(!reset.asBool) {
    assert(phase < nodes.U, "NoC phase is outside the schedule")
    for (initiator <- 0 until nodes) {
      assert(
        PopCount(Seq(
          requestPending(initiator),
          waitingForResponse(initiator),
          heldResponseValid(initiator)
        )) <= 1.U,
        "initiator has more than one transaction state active"
      )
    }
  }
}
