# Isolated mutant prompt template

Create one test-only implementation that compiles but violates the named fault
class for the attached timing contract. Make the smallest plausible change that
causes an observable cycle-level deviation. Do not modify the checker.

Return the mutant source and identify the first trace condition expected to
expose it. A human evaluator will confirm that the mutant violates the contract
before counting checker detection.
