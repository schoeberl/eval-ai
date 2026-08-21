package predictable

import circt.stage.ChiselStage

object EmitTimePredictableMesh4x4 extends App {
  ChiselStage.emitSystemVerilogFile(
    new TimePredictableMesh4x4(wordsPerMemory = 16, dataWidth = 32, frameLength = 16),
    Array("--target-dir", "generated/mesh4x4"),
    Array("--lowering-options=disallowPackedArrays,disallowLocalVariables")
  )
}
