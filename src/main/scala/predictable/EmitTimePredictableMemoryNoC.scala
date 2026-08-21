package predictable

import circt.stage.ChiselStage

object EmitTimePredictableMemoryNoC extends App {
  ChiselStage.emitSystemVerilogFile(
    new TimePredictableMemoryNoC(nodes = 4, wordsPerBank = 16, dataWidth = 32, slotLength = 1),
    Array("--target-dir", "generated/memory-noc"),
    Array("--lowering-options=disallowPackedArrays,disallowLocalVariables")
  )
}
