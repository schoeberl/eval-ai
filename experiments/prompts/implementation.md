# Isolated implementation prompt template

Implement the Chisel module described by the attached contract and public
module signature. Treat every functional and timing clause as normative.

Constraints:

- Use Chisel and Scala versions stated in the task manifest.
- Produce synthesizable hardware; do not use simulation-only delays.
- The schedule must advance independently of traffic wherever the contract says
  it is traffic-independent.
- Include only local safety assertions that do not duplicate the testbench.
- Do not consult or reproduce an existing implementation of this task.
- Return the complete implementation source and a short list of assumptions.

This is an isolated measured run. Tests, reference models, mutants, previous
attempts, and golden source are intentionally unavailable.
