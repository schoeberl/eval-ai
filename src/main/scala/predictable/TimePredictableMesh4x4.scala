package predictable

import chisel3._
import chisel3.util.{MuxLookup, PopCount, RegEnable, log2Ceil}

/** A conservative contention-free 4x4 mesh with 12 processor initiators and
  * four corner memories.
  *
  * Processor i owns one fixed slot. Only its transaction may enter the mesh in
  * that slot, and the slot is long enough for the worst-case request and
  * response. This first multi-hop baseline sacrifices throughput for an
  * explicit traffic-independent bound.
  */
class TimePredictableMesh4x4(
    val wordsPerMemory: Int,
    val dataWidth: Int,
    val slotLength: Int = 16
) extends Module {
  val processorCount = 12
  val memoryCount = 4
  val meshSize = 16
  val maximumRoundTripLatency = 14

  require(wordsPerMemory >= processorCount, "memories must hold at least one word per processor")
  require(dataWidth >= 1, "dataWidth must be positive")
  require(
    slotLength >= maximumRoundTripLatency + 1,
    "slotLength must prevent transactions in adjacent slots from overlapping"
  )

  private val addressWidth = math.max(1, log2Ceil(wordsPerMemory))
  private val processorWidth = math.max(1, log2Ceil(processorCount))
  private val ownerWidth = processorWidth
  private val cycleWidth = math.max(1, log2Ceil(slotLength))
  private def packetType = new MeshTransactionPacket(dataWidth, addressWidth, processorWidth)

  private val processorTiles = Vector(1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 13, 14)
  private val memoryTiles = Vector(0, 3, 12, 15)
  private def tileX(tile: Int): Int = tile % 4
  private def tileY(tile: Int): Int = tile / 4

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

    val slotOwner = Output(UInt(ownerWidth.W))
    val cycleInSlot = Output(UInt(cycleWidth.W))
    val networkActive = Output(Bool())
  })

  val owner = RegInit(0.U(ownerWidth.W))
  val cycle = RegInit(0.U(cycleWidth.W))
  io.slotOwner := owner
  io.cycleInSlot := cycle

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
    val memoryIsValid = io.requestMemory(processor) < memoryCount.U
    val addressIsValid = io.requestAddress(processor) < wordsPerMemory.U
    io.requestReady(processor) :=
      !requestPending(processor) &&
        !waitingForResponse(processor) &&
        !heldResponseValid(processor) &&
        memoryIsValid && addressIsValid

    when(io.requestValid(processor) && io.requestReady(processor)) {
      requestPending(processor) := true.B
      pendingWrite(processor) := io.requestWrite(processor)
      pendingMemory(processor) := io.requestMemory(processor)
      pendingAddress(processor) := io.requestAddress(processor)
      pendingWriteData(processor) := io.requestWriteData(processor)
    }

    io.responseValid(processor) := heldResponseValid(processor)
    io.responseWrite(processor) := heldResponseWrite(processor)
    io.responseReadData(processor) := Mux(
      heldResponseValid(processor),
      heldResponseData(processor),
      0.U
    )
    when(heldResponseValid(processor) && io.responseReady(processor)) {
      heldResponseValid(processor) := false.B
    }

    val tile = processorTiles(processor)
    when(cycle === 0.U && owner === processor.U && requestPending(processor)) {
      localInjectionValid(tile) := true.B
      localInjectionPacket(tile).destinationX := MuxLookup(pendingMemory(processor), 0.U)(
        memoryTiles.zipWithIndex.map { case (memoryTile, memory) =>
          memory.U -> tileX(memoryTile).U
        }
      )
      localInjectionPacket(tile).destinationY := MuxLookup(pendingMemory(processor), 0.U)(
        memoryTiles.zipWithIndex.map { case (memoryTile, memory) =>
          memory.U -> tileY(memoryTile).U
        }
      )
      localInjectionPacket(tile).sourceProcessor := processor.U
      localInjectionPacket(tile).memory := pendingMemory(processor)
      localInjectionPacket(tile).address := pendingAddress(processor)
      localInjectionPacket(tile).write := pendingWrite(processor)
      localInjectionPacket(tile).response := false.B
      localInjectionPacket(tile).data := pendingWriteData(processor)
      requestPending(processor) := false.B
      waitingForResponse(processor) := true.B
    }
  }

  val routers = Vector.tabulate(meshSize) { tile =>
    Module(new StaticXYMeshRouter(
      tileX(tile),
      tileY(tile),
      dataWidth,
      addressWidth,
      processorWidth
    ))
  }

  for (tile <- 0 until meshSize) {
    val router = routers(tile)
    for (port <- 0 until MeshPort.Count) {
      router.io.inValid(port) := false.B
      router.io.inPacket(port) := 0.U.asTypeOf(packetType)
    }

    router.io.inValid(MeshPort.Local) := localInjectionValid(tile)
    router.io.inPacket(MeshPort.Local) := localInjectionPacket(tile)

    if (tileY(tile) > 0) {
      val north = routers(tile - 4)
      router.io.inValid(MeshPort.North) := north.io.outValid(MeshPort.South)
      router.io.inPacket(MeshPort.North) := north.io.outPacket
    }
    if (tileX(tile) < 3) {
      val east = routers(tile + 1)
      router.io.inValid(MeshPort.East) := east.io.outValid(MeshPort.West)
      router.io.inPacket(MeshPort.East) := east.io.outPacket
    }
    if (tileY(tile) < 3) {
      val south = routers(tile + 4)
      router.io.inValid(MeshPort.South) := south.io.outValid(MeshPort.North)
      router.io.inPacket(MeshPort.South) := south.io.outPacket
    }
    if (tileX(tile) > 0) {
      val west = routers(tile - 1)
      router.io.inValid(MeshPort.West) := west.io.outValid(MeshPort.East)
      router.io.inPacket(MeshPort.West) := west.io.outPacket
    }
  }

  val memories = Seq.fill(memoryCount)(SyncReadMem(wordsPerMemory, UInt(dataWidth.W)))
  for (memory <- 0 until memoryCount) {
    val tile = memoryTiles(memory)
    val delivered = routers(tile).io.outValid(MeshPort.Local)
    val packet = routers(tile).io.outPacket
    val requestValid = delivered && !packet.response
    val readData = memories(memory).read(packet.address, requestValid && !packet.write)

    when(requestValid && packet.write) {
      memories(memory).write(packet.address, packet.data)
    }

    val responseValid = RegNext(requestValid, false.B)
    val responseWrite = RegEnable(packet.write, requestValid)
    val responseProcessor = RegEnable(packet.sourceProcessor, requestValid)
    val responseAddress = RegEnable(packet.address, requestValid)

    when(responseValid) {
      localInjectionValid(tile) := true.B
      localInjectionPacket(tile).destinationX := MuxLookup(responseProcessor, 0.U)(
        processorTiles.zipWithIndex.map { case (processorTile, processor) =>
          processor.U -> tileX(processorTile).U
        }
      )
      localInjectionPacket(tile).destinationY := MuxLookup(responseProcessor, 0.U)(
        processorTiles.zipWithIndex.map { case (processorTile, processor) =>
          processor.U -> tileY(processorTile).U
        }
      )
      localInjectionPacket(tile).sourceProcessor := responseProcessor
      localInjectionPacket(tile).memory := memory.U
      localInjectionPacket(tile).address := responseAddress
      localInjectionPacket(tile).write := responseWrite
      localInjectionPacket(tile).response := true.B
      localInjectionPacket(tile).data := Mux(responseWrite, 0.U, readData)
    }

    when(delivered) {
      assert(!packet.response, "a response was routed to a memory endpoint")
      assert(packet.memory === memory.U, "request reached the wrong memory")
    }
  }

  for (processor <- 0 until processorCount) {
    val tile = processorTiles(processor)
    val delivered = routers(tile).io.outValid(MeshPort.Local)
    val packet = routers(tile).io.outPacket
    when(delivered) {
      assert(packet.response, "a request was routed to a processor endpoint")
      assert(packet.sourceProcessor === processor.U, "response reached the wrong processor")
      assert(waitingForResponse(processor), "response arrived without an outstanding request")
      assert(!heldResponseValid(processor), "processor response register overflowed")
      heldResponseValid(processor) := true.B
      heldResponseWrite(processor) := packet.write
      heldResponseData(processor) := packet.data
      waitingForResponse(processor) := false.B
    }
  }

  val occupied = VecInit(routers.map(_.io.occupied))
  io.networkActive := occupied.asUInt.orR

  when(cycle === (slotLength - 1).U) {
    cycle := 0.U
    owner := Mux(owner === (processorCount - 1).U, 0.U, owner + 1.U)
  }.otherwise {
    cycle := cycle + 1.U
  }

  when(!reset.asBool) {
    assert(owner < processorCount.U, "slot owner is outside the processor range")
    assert(PopCount(occupied) <= 1.U, "multiple packets occupy the contention-free mesh")
    assert(PopCount(localInjectionValid) <= 1.U, "multiple packets were injected")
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
