# Controlled repeated-generation protocol

This protocol specifies a multi-task evaluation of AI-generated
time-predictable Chisel. It is intended to be fixed before the first measured
run of that evaluation. Changes after data collection starts require a new
protocol version and must not be applied retroactively.

## Initial component trials

`python3 experiments/run-generation.py --task tdma-arbiter --model gpt-6-astra --effort medium --runs 3`
runs a small first-pass and repair study for the TDMA arbiter. Use
`--task predictable-fifo` for the bounded FIFO. The runner
requires an authenticated Codex CLI, Python 3, sbt, Verilator, and Yosys.
The experimental unit is one fresh initial context. Up to two repair
attempts use fresh contexts with the fixed contract, preceding candidate,
and filtered diagnostics. Tool invocations by the model invalidate that
attempt. No manual steering is permitted during a trial.

These trials reuse the pre-existing regression suites, including two
directed checks and one deliberate-fault check per component. The arbiter
suite exercises 1,000 randomized cycles over three configurations and the
FIFO suite exercises 2,000 over four. The suites are held out from candidate
generation. The runner then checks lint, generic synthesis, and iCE40
mapping. The multi-task protocol below calls for newly developed checkers.
The runner writes attempt-level JSON records and logs in the ignored
`experiments/runs/` directory.

## Research question

Can an AI coding agent generate Chisel components that satisfy both functional
behavior and an explicit traffic-independent cycle contract, and how often does
it succeed without repair?

## Experimental unit

One unit is a fresh model context generating one implementation for one task.
The primary pilot uses 20 independent units per task. A unit is not restarted
after a failure; failed elaboration, test, lint, or synthesis outcomes remain in
the denominator.

The task set is frozen in `task-manifest.yaml`. Public implementations, existing
solutions in `src/`, generated tests, and previous run transcripts are excluded
from the model context. The model receives only:

1. the selected timing contract;
2. the required Chisel module signature and build versions;
3. the implementation prompt template; and
4. tool diagnostics permitted by the repair policy.

## Separation of roles

Implementation, checker, and mutant generation use separate fresh contexts.
The checker context receives the contract and public module signature but not
the implementation source. The implementation context never receives checker
source or a golden design. Mutants are generated from the contract and named
fault class, then inspected to ensure that each mutant compiles and actually
violates the stated contract.

This separation reduces correlated errors but does not make the checker
independent of model training data or establish formal correctness.

## Repair policy

- Record first-pass compilation and test outcomes before any repair.
- Permit at most two repair turns for an implementation.
- A repair turn may include compiler, failing-test, lint, or synthesis output,
  but not reference implementation code or expected internal state.
- Stop immediately on success, after the second unsuccessful repair, or when a
  tool exceeds the per-run time limit.
- Preserve every attempted source version and diagnostic transcript outside
  Git under `experiments/runs/`.

## Fixed validation order

1. Chisel elaboration.
2. Directed cycle checks.
3. Seeded randomized differential checks over every manifest configuration.
4. Mutation-checker sensitivity.
5. Verilator lint.
6. Generic Yosys synthesis.
7. iCE40 technology mapping.

Later stages do not erase earlier failures. For example, a design repaired after
a compile failure is a final success but not a first-pass success.

## Primary outcomes

- First-pass success rate with a 95% Wilson interval.
- Final success rate within two repair turns with a 95% Wilson interval.
- Median and range of repair turns among final successes.
- Failure stage distribution.
- Randomized cycles completed and mutants detected.
- Verilator errors and warnings.
- Generic cells, iCE40 LUT4s, and iCE40 flip-flops for successful runs.

Cycle-level functional/timing success is the primary endpoint. Synthesis counts
are descriptive because the tasks are not optimized for area and no
place-and-route frequency is yet measured.

## Reproducibility and exclusions

- Record model identifier, reasoning setting, access time, tool versions,
  complete prompts, responses, source attempts, diagnostics, and random seeds.
- Hash the initial prompt and every source attempt with SHA-256.
- Do not discard outliers or failed runs.
- Mark infrastructure failures separately and rerun them with the same prompt;
  preserve both records.
- Never commit run outputs, emitted RTL, PDFs, logs, or synthesis reports. Only
  the protocol, schemas, source templates, and manually reviewed aggregate data
  definitions belong in Git.

The `run-schema.json` file defines the machine-readable record required for
each unit. Aggregate analysis must consume those records without editing them.
