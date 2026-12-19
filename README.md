# FitQuest (working title)

An idle RPG for Android in the spirit of Old School RuneScape and Idle Iktah. Real-world activity
read from Health Connect powers the game. The full design is in **DESIGN.md**.

## What's implemented

- **Calories become XP.**
  - Resting calories count at 1× and active calories at 10×.
  - 1,000 active kcal with wooden tools takes a skill from level 1 to 15, on the OSRS curve.
- **The world of Hilonde.**
  - 69 locations and 222 routes, generated from `world/hilonde_routes.csv` by `world/generate_world.py`.
  - Location content (towns, shops, stations, resources, enemies) from `world/hilonde_content.csv`, same generator.
    `hilonde_content_current.csv` and `content_catalog.csv` are read-only references the unit tests refresh.
  - You travel one route at a time; Agility sets the longest route you can take.
  - You can change course mid-trip, and walking already done counts toward the new route.
  - Visiting a place discovers it and reveals its neighbors.
  - The Atlas tab lists every place you know, with its route, distance, amenities and resources,
    and can be searched.
- **Travel.**
  - Real distance moves you toward your destination, and calories on the way train Agility.
  - Logged stationary cardio can be applied to travel.
- **18 skills.** Gathering and processing work. Agility trains through travel.
  - Health gains 1/3 of Strength XP and 1/4 of Agility XP.
- **Gemstones:** a 2% chance per ore mined, one gem per metal tier (amethyst through brilliant diamond).
- **Material ladders as data.**
  - Ten metal tiers, wood through demonite and aetherite: ores, smelting, and a smithed pickaxe,
    axe and sword for each tier.
  - Nine woods, each with its own trees and craftable shortbows.
  - Hide items.
- **Tool gating and bonuses.**
  - A tool must be at most one tier below the resource. For example, a wooden pickaxe can't mine iron.
  - Tool tier multiplies both XP and yield.
  - Demonite tools have a 15% chance to auto-process as you gather. Aetherite tools have a 15%
    chance to double the yield.
- **Stations and campfires.**
  - Processing needs a station at the location.
  - Basic cooking can fall back to a campfire anywhere, burning logs as fuel.
  - Cooking can burn food, and the chance drops with level.
- **Inventory.**
  - 16 slots; each item type uses one slot and stacks without limit.
  - When the inventory is full, new item types go to the bank in a bank town, or onto the ground
    elsewhere for 24 hours.
  - The bank is unlimited.
- **Job queue.**
  - 2–16 slots, growing with total level.
  - Jobs run in order. A job that can't run where you are is skipped, not deleted.
  - When nothing in the queue can run, calories go to your selected activity, or by default to
    the lowest skill.
- **Combat simulator.**
  - Fights play out attack by attack, with accuracy, damage, armor and penetration, attack speed,
    and evasion.
  - Melee and ranged styles, with reach rules for each range band.
  - HP regenerates, food is eaten automatically, and arrows can break.
  - On defeat you either switch to skilling or respawn in town, whichever you've set.
  - Metal and leather armor are craftable, including the demonite, aetherite and demonskin set bonuses.
- **Coins and shops.**
  - Coins drop from enemies and are kept in a purse, so they don't use an inventory slot.
  - Shop types (general store, smithy, bakery, bar) have tiers that cap their stock.
  - You buy at an item's value and sell at 40%. Values come from recipes.
- **Production failure.**
  - Every recipe can fail. The chance falls with your level and with station quality.
  - Failed metalwork leaves scrap, and 2 scrap re-smelts into 1 bar.
  - Low-quality stations can't attempt high-tier recipes.
- **Construction.**
  - Planks, nails, clay, stone, gold and cloth.
  - Buy a home lot, then build the house and wings: storage slots, a workshop, kitchen, bedroom,
    study and altar room.
  - Local facilities (crafting stations at 4 quality tiers) can be built outside towns, with limited
    space. Replacing one tears down the old one for partial materials back.
  - Moving home is a locked trip, and it can be cancelled for a refund.
  - Structures wear as you put in effort and can be repaired.
  - Your home is your respawn point.
- **Alchemy.**
  - Eight foraged herbs and monster-drop secondaries go into 13 potions: skill XP boosts, combat
    level boosts and travel boosts.
  - Effects last a set amount of effort. Potions in the same group refresh; different groups stack.
  - Tanning oil makes tough and studded leather craftable.
- **Tutorial quests.** Eight data-driven quests take you from wooden tools to smithing bronze tools.
  The active quest shows its progress at the top of the World tab.
- **Status card:**
  - A progress bar for the current action (next item, enemy HP or build %) and the job count.
  - A collapsible log of the last 25 results, showing successes and failures along with what each
    produced.
- **Queueing:** a − n + stepper on every activity (long-press steps by 10). The amounts of queued
  jobs can be changed in the Queue tab.
- **Developer options (debug builds):**
  - "Finish this action now": one gather or craft attempt with real failure rolls, one kill, the
    rest of a build, or arriving from a trip.
  - Travel distance scale.
- **Welcome-back summary.** It appears after 8 or more hours away and covers calories, distance,
  arrivals, XP, levels and items (including dropped ones).
- **Background sync** runs every 15 minutes and sends notifications for level-ups, arrivals,
  finished jobs and items dropped from a full inventory.

## Not yet implemented

- Farming, Enchanting, town improvements and weekly goals.

## Project layout

```
app/src/main/java/com/fitquest/
  game/      Pure Kotlin rules (no Android)
    Skill.kt       Skills and combat styles
    Materials.kt   Metal, wood and hide ladders
    GameData.kt    Items, equipment, activities (gather, process, combat) and locations
    GameRules.kt   Read-only rules: requirements, limits, plan (queue → selection → auto)
    GameEngine.kt  State changes: energy spending, travel, items, queue, bank, ground
    GameState.kt   Save data
    Balance.kt     All tuning constants
  data/      DataStore save file (one JSON blob)
  health/    Health Connect reads
  sync/      Ledger-based sync and the periodic worker
  notify/    Notifications
  ui/        ViewModel and the Compose screen (World, Skills, Items and Queue tabs)
app/src/test/  Engine and data tests
```

## Getting started

1. Open the folder in Android Studio. If it offers to update AGP, Kotlin or library versions,
   accepting is fine. They're all in `gradle/libs.versions.toml`.
2. Make sure Health Connect is installed on the phone and that your watch or fitness app writes
   calories and distance to it.
3. Run the app, tap **Grant access**, and allow everything, including background access.
4. Run the tests with `./gradlew :app:testDebugUnitTest`. If there's no wrapper jar, run `gradle wrapper` first.

The save format changed in version 2. An older save is replaced with a new game, which is fine
before release.
