package predictable

import circt.stage.ChiselStage

object EmitStaticQueuedCrossbar extends App {
  ChiselStage.emitSystemVerilogFile(
    new StaticQueuedCrossbar(ports = 4, depth = 4, dataWidth = 32, slotLength = 1),
    Array("--target-dir", "generated/queued-crossbar")
  )
}
