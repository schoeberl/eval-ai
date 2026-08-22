package predictable

/** Elaboration-time construction of a cyclic, per-router-output TDM schedule.
  *
  * Every processor/memory pair receives one complete request/response circuit
  * per frame. Reservations are offset by one cycle per registered hop. The
  * exact backtracking placement is deterministic and checks both output and
  * input-port conflicts; unused reservations simply carry no packet.
  */
object StaticMeshSchedule {
  val MeshWidth = 4
  val MeshHeight = 4
  val ProcessorTiles: Vector[Int] = Vector(1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 13, 14)
  val MemoryTiles: Vector[Int] = Vector(0, 3, 12, 15)

  case class RouterAction(
      phase: Int,
      tile: Int,
      input: Int,
      output: Int,
      processor: Int,
      memory: Int,
      response: Boolean
  )

  case class Flow(
      processor: Int,
      memory: Int,
      launchPhase: Int,
      distance: Int,
      actions: Vector[RouterAction]
  )

  case class Schedule(frameLength: Int, flows: Vector[Flow]) {
    require(frameLength > 0)
    require(flows.size == ProcessorTiles.size * MemoryTiles.size)

    val actions: Vector[RouterAction] = flows.flatMap(_.actions)
    val maximumDistance: Int = flows.map(_.distance).max
    val maximumInjectionToResponseLatency: Int = 2 * maximumDistance + 4
    val acceptedRequestBound: Int = frameLength + maximumInjectionToResponseLatency

    val launchPhase: Vector[Vector[Int]] = Vector.tabulate(ProcessorTiles.size) { processor =>
      Vector.tabulate(MemoryTiles.size) { memory =>
        flows.find(flow => flow.processor == processor && flow.memory == memory).get.launchPhase
      }
    }

    /** Table indexed by tile, output port, and phase. MeshPort.Count means idle. */
    val routerTable: Vector[Vector[Vector[Int]]] = Vector.tabulate(MeshWidth * MeshHeight) { tile =>
      Vector.tabulate(MeshPort.Count) { output =>
        Vector.tabulate(frameLength) { phase =>
          actions.find(action =>
            action.tile == tile && action.output == output && action.phase == phase
          ).map(_.input).getOrElse(MeshPort.Count)
        }
      }
    }

    require(actions.groupBy(a => (a.phase, a.tile, a.output)).forall(_._2.size == 1))
    require(actions.groupBy(a => (a.phase, a.tile, a.input)).forall(_._2.size == 1))
    require(flows.groupBy(f => (f.launchPhase, ProcessorTiles(f.processor))).forall(_._2.size == 1))
  }

  private case class Candidate(
      processor: Int,
      memory: Int,
      launchPhase: Int,
      distance: Int,
      actions: Vector[RouterAction],
      resources: Set[(Int, Int, Int, Int)]
  )

  private def x(tile: Int): Int = tile % MeshWidth
  private def y(tile: Int): Int = tile / MeshWidth

  val MaximumDistance: Int = (for {
    processorTile <- ProcessorTiles
    memoryTile <- MemoryTiles
  } yield math.abs(x(processorTile) - x(memoryTile)) +
    math.abs(y(processorTile) - y(memoryTile))).max

  private def route(source: Int, destination: Int): Vector[Int] = {
    val horizontal = if (x(source) <= x(destination)) {
      (x(source) to x(destination)).map(column => y(source) * MeshWidth + column)
    } else {
      (x(source) to x(destination) by -1).map(column => y(source) * MeshWidth + column)
    }
    val verticalTail = if (y(source) < y(destination)) {
      ((y(source) + 1) to y(destination)).map(row => row * MeshWidth + x(destination))
    } else if (y(source) > y(destination)) {
      ((y(source) - 1) to y(destination) by -1).map(row => row * MeshWidth + x(destination))
    } else Seq.empty
    (horizontal ++ verticalTail).toVector
  }

  private def outputPort(from: Int, to: Int): Int = {
    if (to == from - MeshWidth) MeshPort.North
    else if (to == from + 1) MeshPort.East
    else if (to == from + MeshWidth) MeshPort.South
    else if (to == from - 1) MeshPort.West
    else throw new IllegalArgumentException(s"tiles $from and $to are not neighbors")
  }

  private def arrivalPort(from: Int, to: Int): Int = outputPort(to, from)

  private def candidate(
      processor: Int,
      memory: Int,
      launchPhase: Int,
      frameLength: Int
  ): Candidate = {
    def phase(offset: Int): Int = (launchPhase + offset) % frameLength
    val requestRoute = route(ProcessorTiles(processor), MemoryTiles(memory))
    val responseRoute = route(MemoryTiles(memory), ProcessorTiles(processor))
    val distance = requestRoute.size - 1
    require(responseRoute.size - 1 == distance)

    val requestActions = (1 until requestRoute.size).map { hop =>
      RouterAction(
        phase(hop),
        requestRoute(hop - 1),
        if (hop == 1) MeshPort.Local else arrivalPort(requestRoute(hop - 2), requestRoute(hop - 1)),
        outputPort(requestRoute(hop - 1), requestRoute(hop)),
        processor,
        memory,
        response = false
      )
    }
    val requestDelivery = RouterAction(
      phase(distance + 1),
      MemoryTiles(memory),
      arrivalPort(requestRoute(requestRoute.size - 2), requestRoute.last),
      MeshPort.Local,
      processor,
      memory,
      response = false
    )
    val responseActions = (1 until responseRoute.size).map { hop =>
      RouterAction(
        phase(distance + 2 + hop),
        responseRoute(hop - 1),
        if (hop == 1) MeshPort.Local else arrivalPort(responseRoute(hop - 2), responseRoute(hop - 1)),
        outputPort(responseRoute(hop - 1), responseRoute(hop)),
        processor,
        memory,
        response = true
      )
    }
    val responseDelivery = RouterAction(
      phase(2 * distance + 3),
      ProcessorTiles(processor),
      arrivalPort(responseRoute(responseRoute.size - 2), responseRoute.last),
      MeshPort.Local,
      processor,
      memory,
      response = true
    )
    val actions = (requestActions :+ requestDelivery) ++ responseActions :+ responseDelivery

    // Resource kind 0 is an output, 1 an input selected by the crossbar, and
    // 2 a local endpoint capture. Simultaneous dequeue and capture are legal.
    val actionResources = actions.flatMap { action =>
      Seq(
        (action.phase, action.tile, 0, action.output),
        (action.phase, action.tile, 1, action.input)
      )
    }
    val captureResources = Seq(
      (phase(0), ProcessorTiles(processor), 2, MeshPort.Local),
      (phase(distance + 2), MemoryTiles(memory), 2, MeshPort.Local)
    )
    val resources = (actionResources ++ captureResources).toSet
    require(resources.size == actionResources.size + captureResources.size,
      s"flow P$processor-M$memory aliases itself in a $frameLength-cycle frame")
    Candidate(processor, memory, launchPhase, distance, actions.toVector, resources)
  }

  /** Every claim on a static resource needs a distinct phase.  Count claims
    * without wrapping them onto a short frame to obtain a congestion lower
    * bound that applies to every cyclic schedule for this route set.
    */
  val ResourceCongestionLowerBound: Int = {
    val unwrappedFrameLength = 2 * MaximumDistance + 5
    val claims = for {
      processor <- ProcessorTiles.indices
      memory <- MemoryTiles.indices
      (_, tile, kind, port) <- candidate(processor, memory, 0, unwrappedFrameLength).resources
    } yield (tile, kind, port)
    claims.groupBy(identity).values.map(_.size).max
  }

  val MinimumFrameLength: Int = ResourceCongestionLowerBound

  def build(frameLength: Int = MinimumFrameLength): Schedule = {
    require(
      frameLength >= MinimumFrameLength,
      s"the frame must be at least the resource-congestion bound $MinimumFrameLength"
    )
    val pairs = for {
      distance <- (1 to 5).reverse
      processor <- ProcessorTiles.indices
      memory <- MemoryTiles.indices
      if route(ProcessorTiles(processor), MemoryTiles(memory)).size - 1 == distance
    } yield (processor, memory)

    val candidates = pairs.map { case pair @ (processor, memory) =>
      val phaseOrder = (0 until frameLength).map(offset =>
        (processor * MemoryTiles.size + memory + offset) % frameLength
      )
      pair -> phaseOrder.map(phase => candidate(processor, memory, phase, frameLength)).toVector
    }.toMap
    val pairOrder = pairs.zipWithIndex.toMap

    def search(
        remaining: Vector[(Int, Int)],
        used: Set[(Int, Int, Int, Int)]
    ): Option[Vector[Candidate]] = {
      if (remaining.isEmpty) Some(Vector.empty)
      else {
        val available = remaining.map { pair =>
          pair -> candidates(pair).filter(_.resources.forall(resource => !used(resource)))
        }
        if (available.exists(_._2.isEmpty)) None
        else {
          val (selectedPair, selectedCandidates) = available.minBy { case (pair, choices) =>
            (choices.size, pairOrder(pair))
          }
          val rest = remaining.filterNot(_ == selectedPair)
          val leastConstrainingFirst = selectedCandidates.sortBy { selected =>
            rest.iterator.flatMap(candidates).count(other =>
              other.resources.exists(selected.resources.contains)
            )
          }
          leastConstrainingFirst.iterator.flatMap { selected =>
            search(rest, used ++ selected.resources).map(selected +: _)
          }.take(1).toVector.headOption
        }
      }
    }

    val placed = search(pairs.toVector, Set.empty).getOrElse(
      throw new IllegalArgumentException(
        s"cannot place all processor-memory circuits in a $frameLength-cycle static mesh schedule"
      )
    )
    Schedule(
      frameLength,
      placed.map(selected => Flow(
        selected.processor,
        selected.memory,
        selected.launchPhase,
        selected.distance,
        selected.actions
      )).sortBy(flow => (flow.processor, flow.memory))
    )
  }
}
