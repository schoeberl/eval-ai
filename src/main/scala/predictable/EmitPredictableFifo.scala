package predictable

import circt.stage.ChiselStage

object EmitPredictableFifo extends App {
  ChiselStage.emitSystemVerilogFile(
    new PredictableFifo(depth = 4, dataWidth = 32),
    Array("--target-dir", "generated/fifo")
  )
}
