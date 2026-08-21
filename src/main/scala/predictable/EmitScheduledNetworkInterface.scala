package predictable

import circt.stage.ChiselStage

object EmitScheduledNetworkInterface extends App {
  ChiselStage.emitSystemVerilogFile(
    new ScheduledNetworkInterface(depth = 4, dataWidth = 32, period = 4, slotOffset = 1),
    Array("--target-dir", "generated/network-interface")
  )
}
