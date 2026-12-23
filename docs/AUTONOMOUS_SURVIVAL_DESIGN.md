# Autonomous survival design

Status: all eight tasks are implemented; the results are under "Measured". The findings below describe `main` at
`675220c` (1.9.1), before the implementation.
Board: https://claude.ai/artifact/PLpnH2G9q2d9JpuZRwQU4H

## Decision

Steve gets a **needs system**: five server-computed needs that create goals. When every need is satisfied, the
Minecraft advancement tree supplies the next goal. The LLM is used only when no local plan exists.

Success: starting with no items, one Steve survives 10 game days (240,000 ticks, 200 minutes) with 0 human commands,
at most 24 LLM calls per game day, at most 3 deaths in total, and an iron pickaxe obtained.

## What blocked autonomy in 1.9.1

| Finding | Where |
|---|---|
| The only self-created goal is "Deposit excess inventory", off by default. It has no verifiable constraint, so it can never be confirmed complete. | `AutonomyController.maybeCreateProactiveGoal`, `GoalEvaluator` |
| Self-created goals may only deposit, inspect, equip, withdraw or follow. Mining, crafting, eating and fighting are refused. | `AutonomyController.originAllowsTasks` |
| `search_resource` accepts a radius up to 64, but 512 samples in steps of 2 run out at about 8 blocks. | `SearchResourceAction.buildCandidateBudget` |
| Mining never reads the location that `search_resource` stores in memory. | `MineBlockAction` |
| There is no reaction to damage or low health. | `SteveEntity.registerGoals` |
| Death drops the inventory and ends the agent. | `SteveEntity.die` |
| Nothing keeps Steve's chunk loaded, so he stops once it unloads. In a loaded chunk that no longer ticks he keeps working. | no chunk ticket in `src/main`; `SteveEntity.ensureServerTick` |
| A blocked goal is not retried. The LLM budget is per goal, so an endless stream of self-created goals has no total cap. | `AutonomyController.blockGoal`, `GoalBudget` |
| The per-Steve mode override is stored, but no command sets it. | `SteveMemory.setAutonomyModeOverride` |

## Tasks, in dependency order

Every number is a default for a new key under `[autonomy]` in `SteveConfig`.

### 1. Eyes: real resource search (implemented)
- Scan loaded chunk sections nearest first. Skip a section when `LevelChunkSection.maybeHas` says the block is absent.
- `searchRadius = 32`, `searchBlocksPerTick = 4096` (one full section per tick per Steve).
- Only blocks with an open side are reported, so Steve does not see ore sealed in rock.
- The planner sends `search_resource` before `gather`: the search walks Steve to the block, then gathering starts there.
- Done when: a GameTest finds and mines a block placed 24 blocks away.

### 2. Reflexes: act without the LLM (implemented)
- Checked every `reflexIntervalTicks = 10`, before the executive. A reflex interrupts the action, then the same goal
  is observed again and replanned.
- A threat is a mob that targets Steve or has just hurt him. Most hostile mobs ignore Steve, so he ignores them too.
- Flee when health <= 6 and a threat is within 12 blocks. Otherwise fight a threat within 8 blocks. Creepers and tame
  animals are never fought. A Steve who cannot get away fights.
- Eat when health <= 14, food is carried and no threat is within 8 blocks. (Steve has no hunger; food restores health.)
- Done when: GameTests cover flee, fight and eat with a planner that fails if called.

### 3. Awake: stay active and retry (implemented)
- Hold a loading and simulating chunk ticket around each `PROACTIVE` Steve: `anchorRadius = 4`, renewed every 40 ticks,
  `maxAnchoredSteves = 4`. Release it on stop, pause, death and removal.
- A blocked goal returns after `blockedRetryTicks = 2400`, doubling each time, at most 3 times. It returns earlier when
  the missing item appears. Goals the player stopped never return.
- The outer two chunks of that radius are loaded but do not tick.
- Known limit: a dedicated server may pause when empty (`pause-when-empty-seconds`). The mod does not override it.
- Done when: a Steve keeps working beyond simulation distance on both loaders.

### 4. Needs become goals (needs 1, 2) (implemented)
Each need is a score from 0 to 100, evaluated every `needIntervalTicks = 100`:

| Need | Score | Goal when low |
|---|---|---|
| Health | health / max health | eat, or retreat and wait |
| Food | carried nutrition / 40 | pick up food, cook raw food when fuel is carried, hunt |
| Shelter | 100 by day; at night 100 only when under cover, else 0 | build a one-block shelter, wait, take it down |
| Kit | pickaxe 65, weapon 20, armor 15, scaled by durability | craft a pickaxe, then a sword |
| Space | free slots / all slots | deposit; craft and place a chest if there is none |

- A score below `needLow = 40` creates one goal, lowest score first. It completes at `needHigh = 70`. A need that ends
  blocked waits `needRetryTicks = 2400`.
- `GoalEvaluator` gains a typed condition "need X >= 70", so every self-created goal is verifiable.
- `originAllowsTasks` reads a server-owned `autonomousActions` list. The LLM cannot change it.
- Self-directed mining breaks natural blocks only, within `autonomyRadius = 128` of home, never in protected regions.
- `maxLlmCallsPerDay = 24` per Steve, counted across all goals in `PROACTIVE` mode. At the cap, only locally planned goals run.
- Stays opt-in: `GOAL_DRIVEN` remains the default, and `/steve mode <name> <mode>` enables `PROACTIVE` per Steve.
- User goals always outrank needs. Reflexes outrank both.
- Done when: a Steve with an empty inventory creates and completes a kit goal with 0 LLM calls.

### 5. Home and second life (needs 3, 4) (implemented)
- Home is where `PROACTIVE` was switched on. His chest is stored in memory.
- Return home before dark, and to the chest when there is too much to carry.
- After death, respawn at home (or the original spawn) after `respawnDelayTicks = 600`, at most 3 times per game day.
  Goals and memory survive. The first goal is to recover the dropped items, abandoned after 6,000 ticks.
- Done when: a killed Steve returns with the same goals and never duplicates items.

### 6. Ladder: long-term direction (needs 1, 4) (implemented)
- Vanilla awards advancements only to a `ServerPlayer`, so Steve cannot earn them. Read their definitions from
  `ServerAdvancementManager` and check the criteria against Steve's inventory instead.
- Version 1 supports `inventory_changed` only: 10 of the 16 advancements in the `story` tab, including stone tools,
  iron and diamond. Unsupported ones are skipped, never guessed. Data packs that use the same trigger work unchanged.
- Runs only when all needs are >= 40. Picks the shallowest unfinished advancement whose supported parents are done.
- Done when: an empty-handed Steve reaches the iron pickaxe in a prepared test area with 0 commands.

### 7. Skills: learn from success (needs 6) (implemented)
- When a goal is verified complete, save its successful steps as a `Plan` template, keyed by goal type and item.
  Skills are data, never code; `CodeExecutionEngine` stays disabled.
- Trusted after 3 verified successes, dropped after 2 consecutive failures, `maxSkills = 64`.
- Stored per server, so all Steves share them. A trusted skill runs before the LLM is asked.
- Every reused step passes the normal validation and permission checks.
- Done when: the fourth run of a goal that first needed the LLM uses 0 calls.

### 8. Proof: the 10-day run (needs 5, 7) (implemented)
- A repeatable run on a fixed seed logs deaths, LLM calls, goals completed and blocked, and time idle.
- Done when: the success line at the top of this note is met on 3 seeds, on both loaders.

## Added while proving it

- What fails several times in a row waits longer each time, up to one game day, so that hopeless food does not eat up his time.
- `prospect` digs for ore that he cannot see; `surface` brings him out of mines, holes, water, ledges and pillars.
- He keeps the last inventory slots free while digging, and his own chests do not count as somebody's build.
- He goes ashore before he builds a shelter.
- `surface` tries another way when a step fails, comes down from treetops and hanging blocks, and jumps only as far as his health allows.
- Five failed walks from one place mean that he is stuck there. He then digs himself out, as he does when no path leads anywhere.
- He remembers places that turned out to be dead ends and does not walk there again. In open water he swims on until he finds land.
- A cave or his own tunnel does not count as open ground, however wide it is.
- A shelter is built only while he stands still on the ground. Natural blocks and his own walls that suffocate him are dug away at once.
- In chunks where nothing else ticks he still ages, floats and breathes like any other mob.
- As for a player, stone broken without a pickaxe drops nothing. This applies in every mode.

## Measured

Every run below used the final code: one Steve, no players, no commands, no items at the start, 240,000 ticks. All thirteen met
the success line.

| Loader | Seed | Deaths | LLM calls | Goals completed | Goals blocked | Idle | Advancement steps |
|---|---|---|---|---|---|---|---|
| NeoForge | 1 | 0 | 0 | 48 | 5 | 2% | 6 |
| NeoForge | 2 | 0 | 0 | 43 | 3 | 2% | 5 |
| NeoForge | 3 | 0 | 0 | 28 | 8 | 1% | 7 |
| NeoForge | 4 | 0 | 0 | 42 | 7 | 4% | 6 |
| NeoForge | 5 | 0 | 0 | 30 | 11 | 1% | 6 |
| NeoForge | 6 | 0 | 0 | 69 | 2 | 3% | 6 |
| NeoForge | 7 | 0 | 0 | 49 | 4 | 2% | 6 |
| NeoForge | 8 | 0 | 0 | 56 | 1 | 2% | 6 |
| NeoForge | 9 | 0 | 0 | 62 | 1 | 2% | 6 |
| NeoForge | 10 | 0 | 0 | 71 | 0 | 3% | 6 |
| Forge | 1 | 0 | 0 | 38 | 0 | 2% | 6 |
| Forge | 2 | 0 | 0 | 39 | 2 | 2% | 6 |
| Forge | 3 | 0 | 0 | 38 | 6 | 1% | 6 |

- The world has animals but no monsters: Minecraft spawns monsters only near players. Fleeing and fighting are covered by GameTests, not by
  these runs.
- No run called the LLM, so the proof says nothing about how he fares with a real model.
- A seed starts in the same area, but a run is not repeatable tick by tick. The round before two last small fixes also passed all
  thirteen, with two deaths: one drowned, one suffocated. The round before that failed on Forge seed 2, and two other Steves
  got stuck for days. The causes of the suffocation and of getting stuck are now covered by tests. The drowning was not explained,
  and terrain that none of these runs met can still stop him.
- Food depends on where he lands. Animals come with newly generated land and hardly any follow, so some Steves live
  on an empty larder for days.
- Repeat with `scripts/survival_proof.sh`; for Forge see `scripts/forge_test_copy.sh`.

## Hard questions

| Task | How does the code know? | Cost | At 10 Steves |
|---|---|---|---|
| Eyes | block states | up to 4,096 blocks per tick | 40,960 blocks per tick; may need a shared budget |
| Reflexes | health, nearby entities | one entity query per 10 ticks | stagger by entity id |
| Awake | tickets held | loaded chunks | capped at 4 anchored |
| Needs | inventory, time, cover | 0 LLM calls to score | 240 calls per day at most |
| Home | stored position | one respawn timer | one home each |
| Ladder | item criteria | 0 LLM calls to choose | progress per Steve |
| Skills | verified goals | 64 records | shared |

## Not chosen

- LLM as mayor, one plan per day: a small model would hold the most important decision, and nothing could verify it.
- Shared job board, tool requests, guard role, role weights: useful only after one Steve can live alone.
- Daily reflection written by the LLM: free-text rules cannot be checked. Skills cover the same need.
- Fixed daily schedule: the needs already react to night.
- Shared place memory, frontier exploration, escape when stuck: good next steps, not needed to start.
- Needs in the K panel, player priorities, questions while working: worth adding next.
- Farming, sleeping, trading: hunting is enough for the first 10 days.
