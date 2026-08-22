package predictable

import chisel3._
import chisel3.util.{MuxLookup, PopCount, RegEnable, log2Ceil}

/** A 4x4 memory mesh with a periodic schedule at every router output.
  *
  * The elaboration-time schedule reserves a complete request and response path
  * for every processor/memory pair. Disjoint links operate concurrently, while
  * all routing decisions remain independent of run-time traffic.
  */
class TimePredictableMesh4x4(
    val wordsPerMemory: Int,
    val dataWidth: Int,
    val frameLength: Int = StaticMeshSchedule.MinimumFrameLength
) extends Module {
  val processorCount = StaticMeshSchedule.ProcessorTiles.size
  val memoryCount = StaticMeshSchedule.MemoryTiles.size
  val meshSize = StaticMeshSchedule.MeshWidth * StaticMeshSchedule.MeshHeight
  val staticSchedule = StaticMeshSchedule.build(frameLength)
  val maximumInjectionToResponseLatency = staticSchedule.maximumInjectionToResponseLatency
  val acceptedRequestBound = staticSchedule.acceptedRequestBound

  require(wordsPerMemory >= processorCount, "memories must hold at least one word per processor")
  require(dataWidth >= 1, "dataWidth must be positive")

  private val addressWidth = math.max(1, log2Ceil(wordsPerMemory))
  private val processorWidth = math.max(1, log2Ceil(processorCount))
  private val phaseWidth = math.max(1, log2Ceil(frameLength))
  private val activityWidth = math.max(1, log2Ceil(meshSize * MeshPort.Count + 1))
  private def packetType = new MeshTransactionPacket(dataWidth, addressWidth, processorWidth)
  private val processorTiles = StaticMeshSchedule.ProcessorTiles
  private val memoryTiles = StaticMeshSchedule.MemoryTiles
  private def tileX(tile: Int): Int = tile % StaticMeshSchedule.MeshWidth
  private def tileY(tile: Int): Int = tile / StaticMeshSchedule.MeshWidth

  val io = IO(new Bundle {
    val requestValid = Input(Vec(processorCount, Bool()))
    val requestReady = Output(Vec(processorCount, Bool()))
    val requestWrite = Input(Vec(processorCount, Bool()))
    val requestMemory = Input(Vec(processorCount, UInt(2.W)))
    val requestAddress = Input(Vec(processorCount, UInt(addressWidth.W)))
    val requestWriteData = Input(Vec(processorCount, UInt(dataWidth.W)))

    val responseValid = Output(Vec(processorCount, Bool()))
    val responseReady = Input(Vec(processorCount, Bool()))
    val responseWrite = Output(Vec(processorCount, Bool()))
    val responseReadData = Output(Vec(processorCount, UInt(dataWidth.W)))

    val phase = Output(UInt(phaseWidth.W))
    val networkPackets = Output(UInt(activityWidth.W))
    val activeLinks = Output(UInt(activityWidth.W))
  })

  val phase = RegInit(0.U(phaseWidth.W))
  io.phase := phase

  val requestPending = RegInit(VecInit(Seq.fill(processorCount)(false.B)))
  val pendingWrite = Reg(Vec(processorCount, Bool()))
  val pendingMemory = Reg(Vec(processorCount, UInt(2.W)))
  val pendingAddress = Reg(Vec(processorCount, UInt(addressWidth.W)))
  val pendingWriteData = Reg(Vec(processorCount, UInt(dataWidth.W)))
  val waitingForResponse = RegInit(VecInit(Seq.fill(processorCount)(false.B)))

  val heldResponseValid = RegInit(VecInit(Seq.fill(processorCount)(false.B)))
  val heldResponseWrite = Reg(Vec(processorCount, Bool()))
  val heldResponseData = Reg(Vec(processorCount, UInt(dataWidth.W)))

  val localInjectionValid = Wire(Vec(meshSize, Bool()))
  val localInjectionPacket = Wire(Vec(meshSize, packetType))
  for (tile <- 0 until meshSize) {
    localInjectionValid(tile) := false.B
    localInjectionPacket(tile) := 0.U.asTypeOf(packetType)
  }

  for (processor <- 0 until processorCount) {
    val addressIsValid = io.requestAddress(processor) < wordsPerMemory.U
    io.requestReady(processor) :=
      !requestPending(processor) &&
        !waitingForResponse(processor) &&
        !heldResponseValid(processor) &&
        addressIsValid

    when(io.requestValid(processor) && io.requestReady(processor)) {
      requestPending(processor) := true.B
      pendingWrite(processor) := io.requestWrite(processor)
      pendingMemory(processor) := io.requestMemory(processor)
      pendingAddress(processor) := io.requestAddress(processor)
      pendingWriteData(processor) := io.requestWriteData(processor)
    }

    io.responseValid(processor) := heldResponseValid(processor)
    io.responseWrite(processor) := heldResponseWrite(processor)
    io.responseReadData(processor) := Mux(heldResponseValid(processor), heldResponseData(processor), 0.U)
    when(heldResponseValid(processor) && io.responseReady(processor)) {
      heldResponseValid(processor) := false.B
    }

    val opportunity = MuxLookup(pendingMemory(processor), false.B)(
      staticSchedule.launchPhase(processor).zipWithIndex.map { case (launch, memory) =>
        memory.U -> (phase === launch.U)
      }
    )
    val tile = processorTiles(processor)
    when(requestPending(processor) && opportunity) {
      localInjectionValid(tile) := true.B
      localInjectionPacket(tile).sourceProcessor := processor.U
      localInjectionPacket(tile).address := pendingAddress(processor)
      localInjectionPacket(tile).write := pendingWrite(processor)
      localInjectionPacket(tile).data := pendingWriteData(processor)
      requestPending(processor) := false.B
      waitingForResponse(processor) := true.B
    }
  }

  val routers = Vector.tabulate(meshSize) { tile =>
    Module(new StaticTdmMeshRouter(
      dataWidth,
      addressWidth,
      processorWidth,
      frameLength,
      staticSchedule.routerTable(tile)
    ))
  }

  for (tile <- 0 until meshSize) {
    val router = routers(tile)
    router.io.phase := phase
    for (port <- 0 until MeshPort.Count) {
      router.io.inValid(port) := false.B
      router.io.inPacket(port) := 0.U.asTypeOf(packetType)
    }
    router.io.inValid(MeshPort.Local) := localInjectionValid(tile)
    router.io.inPacket(MeshPort.Local) := localInjectionPacket(tile)

    if (tileY(tile) > 0) {
      val north = routers(tile - StaticMeshSchedule.MeshWidth)
      router.io.inValid(MeshPort.North) := north.io.outValid(MeshPort.South)
      router.io.inPacket(MeshPort.North) := north.io.outPacket(MeshPort.South)
    }
    if (tileX(tile) < StaticMeshSchedule.MeshWidth - 1) {
      val east = routers(tile + 1)
      router.io.inValid(MeshPort.East) := east.io.outValid(MeshPort.West)
      router.io.inPacket(MeshPort.East) := east.io.outPacket(MeshPort.West)
    }
    if (tileY(tile) < StaticMeshSchedule.MeshHeight - 1) {
      val south = routers(tile + StaticMeshSchedule.MeshWidth)
      router.io.inValid(MeshPort.South) := south.io.outValid(MeshPort.North)
      router.io.inPacket(MeshPort.South) := south.io.outPacket(MeshPort.North)
    }
    if (tileX(tile) > 0) {
      val west = routers(tile - 1)
      router.io.inValid(MeshPort.West) := west.io.outValid(MeshPort.East)
      router.io.inPacket(MeshPort.West) := west.io.outPacket(MeshPort.East)
    }
  }

  val memories = Seq.fill(memoryCount)(SyncReadMem(wordsPerMemory, UInt(dataWidth.W)))
  for (memory <- 0 until memoryCount) {
    val tile = memoryTiles(memory)
    val delivered = routers(tile).io.outValid(MeshPort.Local)
    val packet = routers(tile).io.outPacket(MeshPort.Local)
    val requestValid = delivered
    val readData = memories(memory).read(packet.address, requestValid && !packet.write)

    when(requestValid && packet.write) {
      memories(memory).write(packet.address, packet.data)
    }

    val responseValid = RegNext(requestValid, false.B)
    val responseWrite = RegEnable(packet.write, requestValid)
    val responseProcessor = RegEnable(packet.sourceProcessor, requestValid)

    when(responseValid) {
      localInjectionValid(tile) := true.B
      localInjectionPacket(tile).sourceProcessor := responseProcessor
      localInjectionPacket(tile).address := 0.U
      localInjectionPacket(tile).write := responseWrite
      localInjectionPacket(tile).data := Mux(responseWrite, 0.U, readData)

      val expectedPhase = MuxLookup(responseProcessor, 0.U)(
        staticSchedule.flows.filter(_.memory == memory).map { flow =>
          val injection = (flow.launchPhase + flow.distance + 2) % frameLength
          flow.processor.U -> injection.U
        }
      )
      assert(phase === expectedPhase, "memory response missed its reserved return circuit")
    }

  }

  for (processor <- 0 until processorCount) {
    val tile = processorTiles(processor)
    val delivered = routers(tile).io.outValid(MeshPort.Local)
    val packet = routers(tile).io.outPacket(MeshPort.Local)
    when(delivered) {
      assert(packet.sourceProcessor === processor.U, "response reached the wrong processor")
      assert(waitingForResponse(processor), "response arrived without an outstanding request")
      assert(!heldResponseValid(processor), "processor response register overflowed")
      heldResponseValid(processor) := true.B
      heldResponseWrite(processor) := packet.write
      heldResponseData(processor) := packet.data
      waitingForResponse(processor) := false.B
    }
  }

  val occupiedCounts = routers.map(_.io.occupiedInputs)
  io.networkPackets := occupiedCounts.reduce(_ +& _)
  val linkValids = routers.flatMap(router => Seq(
    router.io.outValid(MeshPort.North),
    router.io.outValid(MeshPort.East),
    router.io.outValid(MeshPort.South),
    router.io.outValid(MeshPort.West)
  ))
  io.activeLinks := PopCount(linkValids)

  phase := Mux(phase === (frameLength - 1).U, 0.U, phase + 1.U)

  when(!reset.asBool) {
    assert(phase < frameLength.U, "mesh phase is outside the static frame")
    for (processor <- 0 until processorCount) {
      assert(
        PopCount(Seq(
          requestPending(processor),
          waitingForResponse(processor),
          heldResponseValid(processor)
        )) <= 1.U,
        "processor has multiple transaction states active"
      )
    }
  }
}
