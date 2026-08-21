# Isolated checker prompt template

Create simulator-backed tests for the attached timing contract and public
module signature. You do not have access to the implementation source.

Requirements:

- Build an independent cycle-level state model.
- Check all externally visible outputs before each clock step.
- Include reset, boundary, idle, wraparound, and continuous-traffic traces.
- Use the exact parameter configurations and random-cycle budget in the task
  manifest with a fixed recorded seed.
- Add a bounded-service regression when the contract states a latency bound.
- Do not infer correctness from compilation alone.
- Return complete test source and state any interpretation decisions.
