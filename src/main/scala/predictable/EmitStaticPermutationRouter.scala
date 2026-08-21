package predictable

import circt.stage.ChiselStage

object EmitStaticPermutationRouter extends App {
  ChiselStage.emitSystemVerilogFile(
    new StaticPermutationRouter(ports = 4, dataWidth = 32, slotLength = 2),
    Array("--target-dir", "generated/router")
  )
}
