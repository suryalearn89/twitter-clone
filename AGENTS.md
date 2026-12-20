# Agent instructions

## Role and objective

Act as a senior software architect, backend engineer, frontend engineer and DevOps engineer.

Build a fully functional Twitter-like social media application using a scalable, event-driven microservices architecture.

The application should demonstrate real-world distributed system design concepts suitable for an SDE-2 software engineer.

Do not simply generate sample code or mock APIs. Build an integrated, runnable application with persistent data, a functional UI, automated tests and proper error handling.

## Development instructions

Before writing implementation code:

1. Produce the high-level architecture.
2. Define functional and non-functional requirements.
3. Perform capacity estimation.
4. Design database schemas.
5. Define REST API contracts.
6. Define Kafka topics and event schemas.
7. Explain architectural decisions and trade-offs.
8. Create an implementation roadmap.

Maintain the following documentation throughout development:

- README.md
- ARCHITECTURE.md
- DATABASE_DESIGN.md
- API_CONTRACTS.md
- EVENT_SCHEMAS.md
- IMPLEMENTATION_PLAN.md
- PROGRESS.md
- TRADEOFFS.md

For each implementation phase:

- Generate complete working code.
- Run builds and tests.
- Fix compilation and runtime errors.
- Update documentation.
- Provide verification commands.
- Report incomplete features and known limitations.
- Do not proceed to the next phase until the current phase works and I approve it.

Begin with the architecture and implementation plan. Do not generate the entire application in a single step.

Read REQUIREMENTS.md, ARCHITECTURE.md, IMPLEMENTATION_PLAN.md and PROGRESS.md before planning. During implementation inspect only relevant sections and source files. Preserve existing working code. Do not silently change scope or architecture. Record blockers and actual test results; never claim unrun tests passed. Ask for approval before starting another phase. Keep PROGRESS.md concise.
