package predictable

import circt.stage.ChiselStage

object EmitTdmaArbiter extends App {
  ChiselStage.emitSystemVerilogFile(
    new TdmaArbiter(clients = 4, slotLength = 2),
    Array("--target-dir", "generated")
  )
}
