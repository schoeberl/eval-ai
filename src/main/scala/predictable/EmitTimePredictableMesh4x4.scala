package predictable

import circt.stage.ChiselStage

object EmitTimePredictableMesh4x4 extends App {
  val frameLength = args.headOption.map(_.toInt).getOrElse(StaticMeshSchedule.MinimumFrameLength)
  val targetDirectory = args.lift(1).getOrElse {
    if (args.isEmpty) "generated/mesh4x4" else s"generated/mesh4x4-f$frameLength"
  }
  ChiselStage.emitSystemVerilogFile(
    new TimePredictableMesh4x4(wordsPerMemory = 16, dataWidth = 32, frameLength),
    Array("--target-dir", targetDirectory),
    Array("--lowering-options=disallowPackedArrays,disallowLocalVariables")
  )
}
