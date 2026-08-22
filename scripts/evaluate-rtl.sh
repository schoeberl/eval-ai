#!/usr/bin/env bash

set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_root"

mkdir -p tmp/evaluation

sbt test \
  "runMain predictable.EmitTdmaArbiter" \
  "runMain predictable.EmitPredictableFifo" \
  "runMain predictable.EmitScheduledNetworkInterface" \
  "runMain predictable.EmitStaticPermutationRouter" \
  "runMain predictable.EmitStaticQueuedCrossbar" \
  "runMain predictable.EmitTimePredictableMemoryNoC" \
  "runMain predictable.EmitTimePredictableMesh4x4" \
  "runMain predictable.EmitTimePredictableMesh4x4 14 generated/mesh4x4-f14" \
  "runMain predictable.EmitTimePredictableMesh4x4 16 generated/mesh4x4-f16"

verilator --lint-only -Wall -Wno-fatal --top-module TdmaArbiter \
  generated/TdmaArbiter.sv >tmp/evaluation/arbiter-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module PredictableFifo \
  generated/fifo/PredictableFifo.sv >tmp/evaluation/fifo-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module ScheduledNetworkInterface \
  generated/network-interface/PredictableFifo.sv \
  generated/network-interface/ScheduledNetworkInterface.sv \
  >tmp/evaluation/network-interface-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module StaticPermutationRouter \
  generated/router/StaticPermutationRouter.sv \
  >tmp/evaluation/router-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module StaticQueuedCrossbar \
  generated/queued-crossbar/PredictableFifo.sv \
  generated/queued-crossbar/StaticQueuedCrossbar.sv \
  >tmp/evaluation/queued-crossbar-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module TimePredictableMemoryNoC \
  generated/memory-noc/memories_16x32.sv \
  generated/memory-noc/TimePredictableMemoryNoC.sv \
  >tmp/evaluation/memory-noc-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module TimePredictableMesh4x4 \
  generated/mesh4x4/*.sv \
  >tmp/evaluation/mesh4x4-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module TimePredictableMesh4x4 \
  generated/mesh4x4-f14/*.sv \
  >tmp/evaluation/mesh4x4-f14-lint.log 2>&1
verilator --lint-only -Wall -Wno-fatal --top-module TimePredictableMesh4x4 \
  generated/mesh4x4-f16/*.sv \
  >tmp/evaluation/mesh4x4-f16-lint.log 2>&1

yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/TdmaArbiter.sv; synth -top TdmaArbiter; tee -o tmp/evaluation/arbiter.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/fifo/PredictableFifo.sv; synth -top PredictableFifo; tee -o tmp/evaluation/fifo.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/network-interface/PredictableFifo.sv generated/network-interface/ScheduledNetworkInterface.sv; synth -top ScheduledNetworkInterface; tee -o tmp/evaluation/network-interface.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/router/StaticPermutationRouter.sv; synth -top StaticPermutationRouter; tee -o tmp/evaluation/router.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/queued-crossbar/PredictableFifo.sv generated/queued-crossbar/StaticQueuedCrossbar.sv; synth -top StaticQueuedCrossbar; tee -o tmp/evaluation/queued-crossbar.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/memory-noc/memories_16x32.sv generated/memory-noc/TimePredictableMemoryNoC.sv; synth -top TimePredictableMemoryNoC; tee -o tmp/evaluation/memory-noc.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/mesh4x4/*.sv; synth -top TimePredictableMesh4x4; tee -o tmp/evaluation/mesh4x4.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/mesh4x4-f14/*.sv; synth -top TimePredictableMesh4x4; tee -o tmp/evaluation/mesh4x4-f14.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/mesh4x4-f16/*.sv; synth -top TimePredictableMesh4x4; tee -o tmp/evaluation/mesh4x4-f16.json stat -json'

yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/TdmaArbiter.sv; synth_ice40 -top TdmaArbiter; tee -o tmp/evaluation/arbiter-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/fifo/PredictableFifo.sv; synth_ice40 -top PredictableFifo; tee -o tmp/evaluation/fifo-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/network-interface/PredictableFifo.sv generated/network-interface/ScheduledNetworkInterface.sv; synth_ice40 -top ScheduledNetworkInterface; tee -o tmp/evaluation/network-interface-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/router/StaticPermutationRouter.sv; synth_ice40 -top StaticPermutationRouter; tee -o tmp/evaluation/router-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/queued-crossbar/PredictableFifo.sv generated/queued-crossbar/StaticQueuedCrossbar.sv; synth_ice40 -top StaticQueuedCrossbar; tee -o tmp/evaluation/queued-crossbar-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/memory-noc/memories_16x32.sv generated/memory-noc/TimePredictableMemoryNoC.sv; synth_ice40 -top TimePredictableMemoryNoC; tee -o tmp/evaluation/memory-noc-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/mesh4x4/*.sv; synth_ice40 -top TimePredictableMesh4x4; tee -o tmp/evaluation/mesh4x4-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/mesh4x4-f14/*.sv; synth_ice40 -top TimePredictableMesh4x4; tee -o tmp/evaluation/mesh4x4-f14-ice40.json stat -json'
yosys -q -p \
  'read_verilog -D SYNTHESIS -sv generated/mesh4x4-f16/*.sv; synth_ice40 -top TimePredictableMesh4x4; tee -o tmp/evaluation/mesh4x4-f16-ice40.json stat -json'

printf '%-20s %10s %10s %10s %10s\n' Component Cells iCE40-LUT4 iCE40-FF Warnings
for component in arbiter fifo network-interface router queued-crossbar memory-noc mesh4x4 mesh4x4-f14 mesh4x4-f16; do
  cells="$(jq -r '.design.num_cells' "tmp/evaluation/$component.json")"
  luts="$(jq -r '.design.num_cells_by_type.SB_LUT4 // 0' "tmp/evaluation/$component-ice40.json")"
  flip_flops="$(jq '[.design.num_cells_by_type | to_entries[] | select(.key | test("^SB_DFF")) | .value] | add // 0' "tmp/evaluation/$component-ice40.json")"
  warnings="$(rg -c '^%Warning' "tmp/evaluation/$component-lint.log" || true)"
  printf '%-20s %10s %10s %10s %10s\n' \
    "$component" "$cells" "$luts" "$flip_flops" "${warnings:-0}"
done

if git ls-files | rg '(^|/)(target|generated|output|tmp|build)/|\.(pdf|aux|bbl|blg|log|out|class|jar|fls|fdb_latexmk|synctex\.gz)$'; then
  echo "Generated artifacts are tracked by Git" >&2
  exit 1
fi

echo "All tests, lint runs, synthesis runs, and repository hygiene checks passed."
