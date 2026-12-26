<p align="center">
  <img src="docs/icon.svg" width="128" height="128" alt="Steve AI icon">
</p>

# Steve AI - Autonomous AI Agent for Minecraft

We built Cursor for Minecraft. Instead of AI that helps you write code, you get AI agents that actually play the game with you.

This repository is a maintained fork of [YuvDwi/Steve](https://github.com/YuvDwi/Steve), focused on production hardening, safer agent execution, automated testing, reproducible releases, and ongoing open-source maintenance.

https://github.com/user-attachments/assets/23f0ccdd-7a7a-4d49-9dd9-215ebf67265a

## What It Does

Steve acts as an Agent, or a series of Agents if you choose to employ all of them. You describe what you want, and he understands the context and executes. Same concept here, except instead of code editing, you get embodied Steves that operate in your Minecraft world.

The interface is simple: press `` ` `` (the grave/backtick key) to open a panel, type what you need. The agents handle the interpretation, planning, and execution. Say "mine some iron" and the agent reasons about where iron spawns, navigates to the appropriate depth, locates ore veins, and extracts the resources. Ask for a house and it considers the available materials, generates an appropriate structure, and builds it block by block.

What makes this interesting is the multi-agent coordination. When multiple Steves work on the same task, they don't just independently execute, they actively coordinate to avoid conflicts and optimize workload distribution. Tell three agents to build a castle and they'll automatically partition the structure, divide sections among themselves, and parallelize the construction.

The agents aren't following predefined scripts. They're operating off natural language instructions, which means:
- **Resource extraction** where agents determine optimal mining locations and strategies
- **Autonomous building** with agents planning layouts and material usage
- **Combat and defense** where agents assess threats and coordinate responses
- **Exploration and gathering** with pathfinding and resource location
- **Collaborative execution** with automatic workload balancing and conflict resolution

## Quick Start

**You need:**
- Minecraft 26.3 (Wilderness Bound) with Forge 66.1.9 or NeoForge 26.3.0.119
- Java 25
- An OpenAI API key (or Groq/Gemini if you prefer)

**Installation:**
1. Download the JAR for your loader from releases (`steve-ai-mod-<version>.jar` for Forge, `steve-ai-mod-neoforge-<version>.jar` for NeoForge)
2. Put it in your `mods` folder
3. Launch Minecraft
4. Copy `config/steve-common.toml.example` to `config/steve-common.toml`
5. Add your API key to the config

**Config example:**
```toml
[openai]
apiKey = "your-api-key-here"
model = "gpt-3.5-turbo"
maxTokens = 1000
temperature = 0.7
```

Then spawn a Steve with `/steve spawn Bob` and press `` ` `` (the key below Esc on US keyboards) to start giving commands. You can change the key in Controls: look for "Open Steve Panel".

## Usage Examples

```
"mine 20 iron ore"
"build a house near me"
"help Alex with the tower"
"defend me from zombies"
"follow me"
"gather wood from that forest"
"make a cobblestone platform here"
"attack that creeper"
```

The agents are pretty good at figuring out what you mean. You don't need to be super specific.

## Technical Architecture

### System Overview

Each Steve has a persistent, bounded executive. A user command becomes an `AgentGoal`, not a one-shot string. The executive observes the server world, requests a small planning horizon asynchronously, delegates tick-based actions to `ActionExecutor`, evaluates the result, and recovers or replans without requiring another command.

**Core execution flow:**
1. User input captured through `/steve goal` or the GUI
2. `AutonomyController` creates a persistent goal with provenance, constraints, parent relation, and budget
3. `ObservationService` creates a bounded immutable `ObservationSnapshot`
4. `TaskPlanner` receives the goal, active subgoal, relevant memory, recent results, failed approaches, action schemas, and remaining budget
5. `ResponseParser` accepts only the bounded operational decision schema
6. `Plan` and `PlanStep` represent the current receding horizon
7. `ActionExecutor` runs one action at a time on server ticks
8. `GoalEvaluator` verifies deterministic completion
9. `RecoveryEngine` retries, creates prerequisite goals, records protected locations, or requests a fresh horizon
10. `SteveMemory` stores bounded episodic, spatial, failure, and goal history

HTTP remains asynchronous. World, inventory, navigation, entity, and NBT mutations remain on the server thread.

### Core Components

**LLM Integration** (`com.steve.ai.llm`)
- **GeminiClient, GroqClient, OpenAIClient**: Pluggable LLM providers for agent reasoning
- **TaskPlanner**: Orchestrates LLM calls with context (conversation history, world state, Steve capabilities)
- **PromptBuilder**: Constructs prompts with available actions, examples, and formatting instructions
- **ResponseParser**: Extracts structured action sequences from LLM responses

**Action System** (`com.steve.ai.action`)
- **ActionExecutor**: Tick-based action runtime. It does not own autonomous goal recovery.
- **BaseAction**: Abstract lifecycle with server-thread start, tick, cancel, finish, and structured result hooks.
- **Plan / PlanStep**: Bounded executable horizon and per-step progress metadata.
- **SearchResourceAction**: Bounded pathfinding-aware resource discovery without teleporting.
- **Available action families**:
  - movement: `pathfind`, `follow`
  - gathering: `mine`, `gather`, `search_resource`, `pickup_item`
  - construction: `place`, `build`
  - inventory: give, deposit, withdraw, equip, unequip, drop, consume, inspect
  - survival processing: `craft`, `smelt`
  - combat: `attack`

**Structure Generation** (`com.steve.ai.structure`)
- **StructureGenerators**: Procedural generation algorithms (houses, castles, towers, barns)
- **StructureTemplateLoader**: NBT file loading from resources
- **BlockPlacement**: Shared data structure for block positioning

**Multi-Agent Collaboration** (`com.steve.ai.action`)
- **CollaborativeBuildManager**: Server-side coordination for parallel building
- **Spatial partitioning**: Automatically divides structures into non-overlapping sections
- **Work distribution**: Assigns sections to available Steves
- **Conflict prevention**: Atomic block placement with position tracking
- **Dynamic rebalancing**: Reassigns work when agents finish early

**Memory & Context** (`com.steve.ai.memory`, `com.steve.ai.perception`)
- **SteveMemory**: Bounded persistent memory for active/pending goals, recent episodes, goal outcomes, spatial facts, protected locations, and failed approaches.
- **WorldFact**: Timestamped, confidence-scored, dimension-aware facts with TTL.
- **EpisodicMemoryEntry**: Compact action/result/goal records.
- **ObservationSnapshot**: Immutable point-in-time perception, distinct from historical memory.
- **ObservationService**: Cooldown-based perception scheduler with bounded relevance selection.
- **StructureRegistry**: Catalogs built structures for reference and avoidance.

**Autonomous Executive** (`com.steve.ai.autonomy`)
- **AutonomyController**: Goal queue, observe/plan/act/evaluate/recover loop, asynchronous planning, interruption semantics, prerequisites, and budgets.
- **AutonomyMode**: `OFF`, `GOAL_DRIVEN`, and `PROACTIVE`.
- **RecoveryEngine / FailureTracker**: Deterministic recovery and repeated-strategy protection.
- **Needs** (`needs`): Scores survival needs from the server world and plans the next step for each without an LLM.
- **ReflexController**: Flees, fights back, and eats before the executive gets its turn.
- **GoalEvaluator**: Conservative verification of inventory, delivery, position, and completed horizons.

**Code Execution** (`com.steve.ai.execution`)
- JavaScript execution is currently disabled. The compatibility facade rejects scripts until
  execution can be bounded by a real timeout and resource-limited sandbox.

### Key Design Decisions

**Tick-Based Execution**
Actions run incrementally across multiple game ticks rather than blocking. This prevents server freezes and maintains responsiveness. Each action's `tick()` method does minimal work per frame and tracks progress internally.

**Fail-closed mobility**
Survival pathfinding is the default. Teleport and flight require both a global config gate (`allowTeleport` / `allowFlight`) and a server-owned per-Steve capability. The LLM cannot grant `ALLOW_TELEPORT`, `ALLOW_FLIGHT`, or `ALLOW_CREATIVE_BUILD` through task parameters. Combat never teleports. Destinations in solid blocks, lava, the void, unloaded chunks, or protected regions are rejected.

**Private operational chat**
Goal progress, failures, and other operational messages go to the current controller, then the owner, then explicitly authorized players. They are never broadcast to the whole server unless `chatFeedbackScope = "broadcast"` is set. Console-issued or ownerless Steves log instead of picking a nearby stranger.

**Goal-driven planning**
The normal mode uses receding-horizon planning. The LLM proposes only a small number of executable tasks. Steve observes again after progress or failure, verifies deterministic conditions, and requests another horizon when the goal remains incomplete. This keeps context and API spending bounded while allowing the world to change.

**Server-thread boundary**
LLM and HTTP futures return immutable response data. The entity tick consumes those results and is the only path that mutates navigation, blocks, entities, inventories, containers, equipment, or NBT.

**Multi-Agent Coordination**
Collaborative builds continue to use deterministic spatial partitioning. Goal and plan identifiers are designed so a future shared job board can be added without changing the single-agent executive.

**Memory Management**
Context windows use bounded recent episodes, top relevant world facts, current plan steps, failed-strategy fingerprints, and current budget. Persisted memory is capped and versioned; transient `BaseAction` instances are never resumed blindly after a restart.

### Integration with Minecraft

**Entity Registration**
Steves are custom EntityType registered via the loader's deferred registry system (Forge or NeoForge). They extend PathfinderMob for vanilla pathfinding integration and implement custom goals for AI behavior.

**Event Hooks**
- ServerStarting: Initialize collaborative build manager
- ServerStopping: Cleanup active tasks and save state
- ClientTick: GUI rendering and input handling

**GUI Implementation**
Custom overlay GUI activated with the grave/backtick key (`` ` ``) by default. Uses Minecraft's Screen class with custom rendering. Text input forwarded to TaskPlanner on submission.

## Building from Source

Use Java 25 with the committed Gradle 9.7.1 wrapper (ForgeGradle 7 requires Gradle 9.3+). CI on GitHub compiles and tests every push and pull request with the same toolchain:

```bash
git clone https://github.com/gnustella-lab/Steve-AI.git
cd Steve-AI
JAVA_HOME=/path/to/jdk25 ./gradlew build
```

`build` produces both loader jars, each including all required runtime libraries:

- Forge: `build/libs/steve-ai-mod-<version>.jar`. The `-slim.jar` artifact is only for development and
  will not load by itself in Minecraft.
- NeoForge: `neoforge/build/libs/steve-ai-mod-neoforge-<version>.jar`.

Build a single loader with `./gradlew :build` (Forge) or `./gradlew :neoforge:build` (NeoForge). On
low-memory machines add `-PneoDisableRecompilation` to skip decompiling Minecraft for the NeoForge
build. To test in development:

```bash
JAVA_HOME=/path/to/jdk25 ./gradlew :runClient          # Forge
JAVA_HOME=/path/to/jdk25 ./gradlew :neoforge:runClient # NeoForge
```

**Project Structure:**

The mod code is loader-neutral and shared by both loaders. Only the entry points differ:

```
src/main/            # Shared code and resources (no Forge/NeoForge imports)
src/forge/           # Forge entry point (com.steve.ai.forge) and META-INF/mods.toml
neoforge/            # NeoForge Gradle project: entry point (com.steve.ai.neoforge) and neoforge.mods.toml
```

```
src/main/java/com/steve/ai/
├── entity/          # Steve entity, spawning, lifecycle
├── llm/             # LLM clients, prompt building, response parsing
├── action/          # Action classes and collaborative build manager
├── structure/       # Procedural generation and template loading
├── memory/          # Context management and world knowledge
├── execution/       # Action runtime and disabled JavaScript compatibility facade
├── client/          # GUI overlay
└── command/         # Minecraft commands (/steve spawn, etc)
```

## Contributing

We welcome contributions! Here's how to get started:

### Reporting Bugs

1. Check [existing issues](https://github.com/gnustella-lab/Steve-AI/issues) first
2. Include:
   - Minecraft/Forge/Steve AI versions
   - Steps to reproduce
   - Expected vs actual behavior
   - Logs from `logs/latest.log`

### Submitting Code

1. **Fork and clone**
   ```bash
   git clone https://github.com/YourUsername/Steve-AI.git
   cd Steve-AI
   ```

2. **Create feature branch**
   ```bash
   git checkout -b feature/your-feature-name
   ```

3. **Make changes**
   - Follow code style (4-space indent, JavaDoc for public APIs)
   - Test with `JAVA_HOME=/path/to/jdk17 gradle build && JAVA_HOME=/path/to/jdk17 gradle runClient`

4. **Submit PR**
   - Clear commit messages
   - Describe changes and reasoning
   - Link related issues

### Code Style

- **Classes**: PascalCase
- **Methods/Variables**: camelCase
- **Constants**: UPPER_SNAKE_CASE
- **Indentation**: 4 spaces
- **Line length**: Max 120 characters
- **Comments**: JavaDoc for public methods

**Adding New Actions:**
1. Extend `BaseAction` in `com.steve.ai.action.actions`
2. Implement `tick()`, `isComplete()`, `onCancel()`
3. Update `PromptBuilder.java` to inform LLM about new action
4. Add example usage in prompt template

## Configuration

Edit `config/steve-common.toml` or start from `config/steve-common.toml.example`:

```toml
[ai]
provider = "groq"
maxTokens = 8000
temperature = 0.7

[autonomy]
enabled = true
mode = "GOAL_DRIVEN" # OFF, GOAL_DRIVEN, PROACTIVE
thinkCooldownTicks = 40
maxPlanHorizon = 4
maxReplansPerGoal = 8
maxRetriesPerStep = 3
maxLlmCallsPerGoal = 12
maxConsecutiveFailures = 5
maxRepeatedFailureFingerprint = 2
perceptionIntervalTicks = 20
maxLlmCallsPerDay = 24   # PROACTIVE only, per Steve
searchRadius = 32
searchBlocksPerTick = 4096
needIntervalTicks = 100  # PROACTIVE only, like the other need* keys
needLow = 40
needHigh = 70
needRetryTicks = 2400
autonomyRadius = 128
reflexes = true
reflexIntervalTicks = 10
fleeHealth = 6
eatHealth = 14

[behavior]
enableChatResponses = true
chatFeedbackScope = "controller" # controller, owner, authorized, broadcast
survivalConstruction = true
creativeConstruction = false
allowTeleport = false
allowFlight = false

[groq]
apiKey = ""
model = "llama-3.1-8b-instant"
```

To use an OpenAI-compatible gateway, edit the existing `[ai]` and `[custom]` sections:

```toml
[ai]
provider = "custom"

[custom]
baseUrl = "https://api.example.com/v1"
apiKey = ""
model = "your-gateway-model-id"
```

Include the gateway's API prefix in `baseUrl`. Steve adds `/chat/completions` unless the URL already ends with it. Enter the gateway key in `apiKey`, or supply it through `STEVE_CUSTOM_API_KEY` in the game or server process. Restart Minecraft or the dedicated server after changing these settings.

Official provider keys can also be supplied through `STEVE_OPENAI_API_KEY`, `STEVE_GROQ_API_KEY`, or `STEVE_GEMINI_API_KEY`. Status output shows whether a key is configured.

Useful commands:

```text
/steve goal <name> <goal>
/steve tell <name> <goal>       # compatibility alias
/steve status <name>
/steve pause <name>
/steve resume <name>
/steve stop <name>              # absolute cancellation, no automatic resume
/steve mode <name> <off|goal_driven|proactive>
/steve report <name>            # days lived, deaths, LLM calls, goals, idle time, advancements
```

`OFF` preserves the legacy command-to-plan path. `GOAL_DRIVEN` is the safe default for explicit user goals. `PROACTIVE` is opt-in and lets Steve look after himself between your orders and pursue his own long-term goals.

### Needs and reflexes

In `PROACTIVE` mode the server scores five needs from 0 to 100. A need below `needLow` becomes a goal, and the goal is
done when the need reaches `needHigh`. Planning these goals never calls the LLM.

| Need | Score | What Steve does |
|---|---|---|
| Health | health / maximum health | eats, or looks for food |
| Food | carried nutrition / 40 | picks up food, cooks carried raw food if he has coal or charcoal, hunts |
| Shelter | 0 at night under open sky, otherwise 100 | closes himself in with dirt or stone, and takes the walls back in the morning |
| Kit | pickaxe 65, weapon 20, armor 15, scaled by wear | crafts a pickaxe and a sword; armor comes with the ladder |
| Space | free slots / all slots | stores bulk items in his own chest, crafting one if needed |

Once his needs are met, a `PROACTIVE` Steve lives on his own:

- **Awake**: the chunks around him stay loaded without players, for up to `maxAnchoredSteves` Steves. An empty dedicated
  server still pauses unless `pause-when-empty-seconds` is `0` or less in `server.properties`.
- **Orders first**: an order that got stuck is tried again up to `maxBlockedRetries` times, or as soon as the missing item
  is there.
- **Home**: he walks home before dark. After death he comes back there with his memory and orders, and fetches what he
  dropped. After `maxDeathsPerDay` deaths he waits until the next day.
- **Ladder**: he works towards the next advancement that asks for items, from the crafting table to iron and diamond
  tools. He cannot earn the advancements themselves, which belong to players.
- **Skills**: a way of working that succeeded three times is reused without asking the LLM, by all Steves of the server.
- What fails again and again waits longer each time, up to a game day.

- `/steve mode <name> proactive` makes the current position home. On his own initiative Steve only takes natural
  blocks and trees, and only hunts adult wild farm animals, within `autonomyRadius` of home and outside protected
  regions. "Natural" is a cautious guess: unusual builds made only of dirt or stone can be mistaken for terrain, so
  protect what matters.
- Your orders replace a need at once. A need that Steve could not satisfy is tried again after `needRetryTicks`.
- `autonomousActions` lists what he may start by himself. The LLM cannot change it.

Reflexes also work in `GOAL_DRIVEN` mode. Steve runs from an attacker at `fleeHealth` or below, fights back above it or
when he cannot get away, always runs from creepers, and eats at `eatHealth` or below when nothing is attacking him. The
interrupted order continues afterwards. Mobs that are not after him are ignored. Set `reflexes = false` to turn this off.

**Performance Tips:**
- Use Groq for fastest inference (recommended for gameplay)
- GPT-4 for better planning but higher latency
- Lower temperature (0.5-0.7) for more deterministic actions

## Current Limitations

- The default `GOAL_DRIVEN` mode can continue user goals across action failures, missing materials, tool prerequisites, and bounded replans. It does not invent unrelated goals.
- A `PROACTIVE` Steve only climbs advancements that ask for items he can make from wood, stone, iron and diamonds. He does not go to the Nether, build a base or trade.
- He hunts for food but does not farm. Animals come with newly generated land and hardly any follow, so his larder can stay empty for days, and without food he cannot heal.
- A goal is marked complete only when a deterministic evaluator can verify it. Combat requires an observed kill; missing targets, timeouts, and unconstrained goals are not treated as success just because an action returned.
- He digs himself out of most places where he gets stuck, but unusual terrain can still stop him.
- Protected regions and descriptor permissions remain authoritative. The executive never falls back to commands, shell execution, reflection, or arbitrary Java execution.
- Resource search and mining are bounded. Steve can still become `BLOCKED` when the configured retry, replan, or LLM budget is exhausted.
- Crafting and smelting are registered and integrated with prerequisite reporting, but full survival reliability depends on the actual world, recipes, containers, navigation, and available materials.

## Future Work

Planned follow-up work:
- richer navigation alternatives and path quality scoring
- more structure templates and deterministic construction planning
- shared job board and role assignment on top of resource reservations
- voice commands via a separate, permissioned input layer
- optional compact memory summaries for very long sessions

## Why We Made This

We wanted to see if the Cursor model could work outside of coding. Turns out it translates pretty well. Same principles: deep environment integration, clear action primitives, persistent context.

Minecraft is actually a good testbed for agent research. Complex enough to be interesting, constrained enough that agents can actually succeed.

Plus it's just fun watching AIs build castles while you explore.

## Credits

- OpenAI/Groq/Google for LLM APIs
- Minecraft Forge for the modding framework
- LangChain/AutoGPT for agent architecture inspiration

## License

MIT

## Issues

Found a bug? [Open an issue in this repository](https://github.com/gnustella-lab/Steve-AI/issues).

### Local-first autonomy

With `[autonomy] localPlanning = true` (default), the goal controller handles
simple `craft`/`make`/`fazer`/`fabricar`, `smelt`/`fundir`,
`gather`/`collect`/`mine`/`coletar`/`minerar`, and `build`/`construir`
requests before initializing or calling a language model. Examples:

- `craft 8 oak_planks` / `fazer 8 tábuas de carvalho`
- `smelt 16 iron ingots` / `fundir 16 ferro`
- `gather 4 oak_log` / `coletar 4 troncos de carvalho`
- `build a house` / `construir uma casa`

Quantities are **desired inventory totals**: with 15 ingots already present,
`smelt 16 iron_ingot` smelts one more. An already satisfied goal completes
without consuming materials. Recipe output batches may exceed the missing count.
Use exact registered item IDs (including mod namespaces), simple English names,
or the Portuguese aliases (`tábuas de carvalho`, `graveto`, `pedregulho`,
`picareta de madeira`, …). Unknown items, compound requests, delivery and
additional constraints remain on the existing LLM path. This is bounded support for known tasks, not
unrestricted offline natural-language understanding.

Set `maxLlmCallsPerGoal = 0` for offline operation. Known local tasks still run;
an unsupported goal blocks with a reason instead of contacting a provider.
Local tasks use the normal action executor, permissions, pause/stop, verification,
and bounded recovery. Missing ingredients can produce local prerequisites;
prerequisite quantities include existing stock and nesting stops at eight levels.
Set `localPlanning = false` to retain LLM planning for user goals (internal
recognized prerequisites can still run locally).

CI runs unit tests and the build, then starts an isolated Minecraft GameTest server
with zero LLM budget and the `steve_local` namespace. To repeat that server suite,
put the offline configuration above in `run-gametest/config/steve-common.toml` and run:

```bash
./gradlew :runGameTestServer -PgameTestNamespaces=steve_local
```

For NeoForge, put the same configuration in `neoforge/run-gametest/config/steve-common.toml` and run
`./gradlew :neoforge:runGameTestServer -PgameTestNamespaces=steve_local`.
The needs and reflexes are covered by `steve_needs`, life without players by `steve_life`, and getting out of holes, water
and other bad places by `steve_escape`. `steve_night` and `steve_dusk` change the world clock and must run on their own.
`steve_skills` needs `maxLlmCallsPerGoal` above 0; it uses a scripted planner, not a real LLM.

`scripts/survival_proof.sh [neoforge|forge] [seed ...]` lets one Steve live ten game days in a natural world without a
command. It takes one to two minutes per seed. Forge does not start from a path with non-ASCII characters and does not
register the Steve tests by itself, so run its tests in a copy made by `scripts/forge_test_copy.sh`.

The default `steve` GameTest namespace retains the existing general server suite.
