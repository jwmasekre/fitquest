# FitQuest Design Doc

Status: draft · Last updated 2026-12-12

All numbers below are **starting values to tune in playtesting**. They are not final balance.
Every constant should end up in `Balance.kt`, so difficulty settings can scale them later.

---

## 1. Core loop

| Real world | Game |
|---|---|
| Resting calories (total − active) | XP and work at **1×** |
| Active calories | XP and work at **10×** |
| Distance walked or run | Travel progress toward the selected location |
| Logged stationary cardio (bike, rower...) | Travel progress at 80 m/min, claimable once per session |

- **Calibration:** 1,000 active kcal with base gear takes a skill from level 1 to 15 (2,411 XP).
  - That gives 2.411 XP per active kcal and 0.241 XP per resting kcal.
  - A sedentary day of about 1,700 kcal earns roughly 410 XP.
- **XP curve:** Old School RuneScape's, max level 99.
- **Where calories go:**
  - While **travelling**, all calories train Agility.
  - **At a location**, calories go to the selected activity, or by default to the activity whose skill is lowest.
- **Gear:** a better tool multiplies both the XP rate and the material yield.

---

## 2. Skills

### Combat (6)

| Skill | Effect | Trained by |
|---|---|---|
| **Attack** | Melee accuracy and melee **minimum** damage | Light attack style |
| **Strength** | **Max** damage (melee *and* ranged) and armor penetration | Heavy attack style |
| **Defense** | Reduces damage taken | Defensive style |
| **Ranged** | Ranged accuracy and ranged **minimum** damage | Any ranged style |
| **Health** | Max HP | Share of Strength XP, share of Agility XP, and damage taken |
| **Agility** | Attack speed and chance that enemies miss | **Travel only** |

### Skilling (12)

| Skill | Type | Produces / does |
|---|---|---|
| Mining | Gathering | Ores, gems, stone |
| Woodcutting | Gathering | Logs |
| Fishing | Gathering | Raw fish |
| Hunting | Gathering | Raw meat, hides, feathers, bones |
| Foraging | Gathering | Herbs, berries, mushrooms, flax, seeds |
| Farming | Gathering (real-time) | Crops and herbs from planted seeds |
| Cooking | Processing | Food (heals in combat) |
| Smithing | Processing | Bars, then metal weapons, armor, tools and arrowheads |
| Crafting | Processing | Leather armor, bows, arrows, jewelry, planks |
| Alchemy | Processing | Potions (combat, skilling and travel buffs) |
| Enchanting | Processing | Bonuses added to gear and jewelry |
| Construction | Processing | Buildings: stations, respawn points, storage |

**Design intent:** no skill is self-sufficient. A pure archer's Health grows only through walking
and getting hit. Ranged damage depends on Strength. Agility comes only from moving in real life.
Diverse training is always the efficient path.

---

## 3. Combat

### 3.1 How calories become combat

- A sync's XP budget `E` (from section 1) buys **fight time**: `seconds = E × 1.5`. So 1,000 active
  kcal is about one hour of fighting.
- **XP works like every other skill.** The style's skill gets `E × weapon multiplier` for the time
  actually fought. Combat stays on the same "1,000 kcal → level 15" pace as skilling.
- **The simulation decides everything else:** kills, drops, damage taken, food eaten, arrows broken,
  and whether you survive. It plays out attack by attack.
- **Why not XP per damage (the original plan)?** Damage per second grows about 30× from level 1 to
  99, but gathering XP per kcal only grows with the tool multiplier (up to 2.5×). XP per damage
  would have made combat far faster than skilling at high levels.
- **What better stats buy:** more kills and drops per calorie, less food used, and the ability to
  survive tougher enemies.
- **Health** gets XP from Strength (1/3) and Agility (1/4), plus 2 XP per point of damage taken.

**HP and recovery**

- HP regenerates in and out of combat at `0.1 + 0.2% of max HP` per second of game time.
  Skilling and travel time count too (1.5 s per XP).
- At an even level match, regen covers most chip damage. Prototype results per hour of fighting:
  - Level 1 vs. rats: no food needed.
  - Level 15 vs. bandit archers: about 40 food.
  - Level 80 vs. lesser demons: about 55 food.
  - Fighting 20+ levels above you: 120–190 food, or death.
- Food is eaten automatically below the player's threshold (25%, 50% or 75%). Eating delays your
  next attack by 1.8 s.
- After a kill, the next enemy appears after 2 s.
- A fight in progress carries over between syncs.

### 3.2 Hit chance

Each attack uses the OSRS-style roll. Compute an attack rating `A` and the defender's evasion rating `D`:

```
if A > D:  hit = 1 − (D + 2) / (2 × (A + 1))
else:      hit = A / (2 × (D + 1))
```

| Rating | Formula |
|---|---|
| Player melee accuracy `A` | `(Attack + 8) × (64 + weapon accuracy bonus) × style accuracy mult` |
| Player ranged accuracy `A` | `(Ranged + 8) × (64 + bow/ammo accuracy bonus) × range-band accuracy mult` |
| Player evasion `D` (vs. enemies) | `(Agility + 8) × (64 + armor evasion bonus)` |

Defense does **not** affect being hit. It only reduces damage taken. Agility is the dodge stat.

### 3.3 Damage dealt

| Value | Formula |
|---|---|
| Max hit | `floor(0.5 + (Strength + 8) × (64 + power bonus) / 640) × style damage mult` |
| Min hit | `floor(maxHit × L / (L + 50))`, where `L` = Attack for melee, Ranged for ranged |
| Damage roll | Uniform between min hit and max hit |
| Armor penetration | `Strength × 0.4 %`, so about 40% of enemy armor is ignored at Strength 99 |

- The power bonus comes from the melee weapon, or from the bow plus ammo.
- At level 1, `L / (L + 50)` gives a min hit of about 2% of max hit; at level 99 it's about 66%. So
  Attack and Ranged steadily remove low rolls.

### 3.4 Damage taken

```
armor     = Defense × 2 + gear armor
effective = armor × (1 − attacker armor penetration)
reduction = effective / (effective + 200)
damage    = max(1, round(enemy roll × (1 − reduction) × style incoming mult))
```

A successful hit always deals at least 1 damage, unless the style mult is 0 (see long range below).

### 3.5 Attack speed

`interval = weapon base interval × (1 − Agility / 250) × style speed mult`

At Agility 99, attacks are about 40% faster. Walking makes you a better fighter.

### 3.6 Styles

**Melee**

| Style | Trains | Accuracy | Damage dealt | Speed (interval) | Damage taken |
|---|---|---|---|---|---|
| Light | Attack | ×1.15 | ×0.8 | ×0.8 (faster) | ×1.0 |
| Heavy | Strength | ×0.9 | ×1.3 | ×1.25 (slower) | ×1.0 |
| Defensive | Defense | ×1.0 | ×0.75 | ×1.0 | ×0.7 |

**Ranged** (all three styles train Ranged)

| Range | Accuracy | Speed | Taken from **melee** enemies | Taken from **ranged** enemies |
|---|---|---|---|---|
| Close | ×1.2 | ×1.0 | ×1.25 | ×1.0 |
| Medium | ×1.0 | ×1.0 | hit chance ×0.5 | ×1.0 |
| Long | ×0.75 | ×1.1 | **none** (can't reach you) | ×0.6 |

- Long range is slow but safe against melee enemies. That's the pure archer's path.
- Enemies with ranged attacks keep long range from being safe everywhere.

**Health XP**

- 1/3 of all Strength XP gained.
- 1/4 of all Agility XP gained.
- 2 XP per point of damage taken.
- Health starts at level 10, and max HP equals the Health level.

### 3.7 Food and defeat

- **Auto-eat:** when HP drops below a threshold the player sets (default 50%), eat the best food in
  the inventory.
- **On defeat** (HP 0, no food left), the player chooses ahead of time between two settings:
  1. **Switch to skilling:** leave combat and train the lowest non-combat skill at this location.
  2. **Respawn:** return to the respawn point at full HP, keeping the inventory. The penalty is the
     walk back.
- **Respawn point:** the starting town until the player builds a home; after that, the home (section 5.2).
- **Auto style:** with no style selected, combat trains the lowest combat skill the equipped weapon
  can train. *(Not implemented yet: v1 uses the style the player picked.)*

### 3.8 Implementation values (v1)

**Weapons**

| Item | Accuracy | Power | Interval |
|---|---|---|---|
| Sword | `4 + 10 × tier` | `3 + 9 × tier` | 2.4 s |
| Shortbow | `4 + 10 × tier` | `2 + 4 × tier`, plus the arrow's power | 2.4 s |

- Demonite swords: ×1.25 power, ×0.9 accuracy.
- Aetherite swords: ×1.25 accuracy, ×0.9 power.

**Arrows**

- Power is `3 + 6 × tier`, and the best arrows in the inventory are used.
- Base break chance is 40% for bronze, falling 5% per tier to a 10% floor.
- Arrows that don't break are recovered.

**Armor**

- Metal armor: `(2 + 6 × tier) × weight`. Weights: helmet 1, shield 1.5, legs 1.5, body 2.5.
- Leather armor: 60% of that, plus evasion `(2 + 2 × tier) × weight`.
- Bows are two-handed, so a shield does nothing while a bow is equipped.

**Enemies (v1)**

| Enemy | Level | HP | Max hit | Attack type | Where |
|---|---|---|---|---|---|
| Giant rat | 2 | 5 | 1 | Melee | Brindle Hollow |
| Cow | 2 | 8 | 1 | Melee | Millbrook, Ironvale |
| Goblin | 5 | 8 | 1 | Melee | Brindle Hollow |
| Bandit archer | 18 | 18 | 3 | Ranged | Millbrook |
| Giant spider | 45 | 45 | 7 | Melee | Ember Peaks |
| Young dragon | 75 | 90 | 14 | Ranged (fire) | Dragon's Maw |
| Lesser demon | 85 | 100 | 16 | Melee | Dragon's Maw |

Any enemy can be fought at any level. Level gating comes from the risk of dying.

---

## 4. Processing and stations

Processing works like gathering: calories become actions, and each action consumes inputs and
produces outputs. When the inputs run out, the player falls back to the auto activity.

| Station | Skills | Where |
|---|---|---|
| **Campfire** (uses logs) | Cooking (basic), Alchemy (basic) | **Anywhere** |
| Range | Cooking (all tiers, lower burn chance) | Towns, or built |
| Furnace | Smithing (smelting ores into bars) | Towns, mining camps, or built |
| Anvil | Smithing (bars into items) | Towns, or built |
| Workbench | Crafting | Towns, or built |
| Alchemy lab | Alchemy (all tiers) | Towns, or built |
| Enchanting altar | Enchanting | Special locations, or built |
| Sawmill | Crafting (logs into planks) | Towns, or built |
| Tannery | Crafting (hide into leather) | Some towns, or built |

**Campfire rules**

- A campfire costs logs per batch of actions.
- Only low-tier recipes can be made on it, for example shrimp, basic meat and a weak healing draught.
- The burn chance is higher than on a range.
- Burn chance drops with Cooking level and reaches 0% some levels above each recipe's requirement.

---

## 5. Construction

Construction is a processing skill. Building is a job, like any other: it takes Construction
levels, materials and **work** (actions, paid for with calories), and it can be queued. You have to
be at the location to build there.

### 5.1 Materials

| Material | Made from | Skill | Notes |
|---|---|---|---|
| **Planks** (all 9 woods) | Logs at a sawmill | Crafting | Plank tier = wood tier |
| **Nails** (all metal tiers) | Bars at an anvil (a batch per bar) | Smithing | Nail tier = metal tier |
| **Clay** | Clay pits | Foraging | Basic builds; also firing bricks later |
| **Stone blocks** | Stone quarries | Mining | Sturdier builds |
| **Decorative** | Gold (ore → bar), cloth (flax → weaving), silk (spidersilk) and more | Mining, Smithing, Crafting | Furniture and high-quality builds |

### 5.2 Player home

**Lot**

- A home can be built in any town after buying a lot with a one-time coin payment.
- Lot prices start from a formula, `500 + 250 × km from Ashford` coins (Ashford 500, Kestrel Harbor
  about 1,850). They'll be set by hand per town once the world fills out, to match how useful each
  location is.
- Each town's lot has a **capacity** in build units (section 11). Towns can differ.

**One home at a time**

- The home is the **respawn point**, replacing the camp/shrine idea.

**Moving**

1. **Pay the moving fee** (coins) and pick the new town.
2. **If the new lot can't fit everything,** the player chooses what to tear down *before leaving*.
   Teardown returns materials as usual (section 5.3).
3. **Travel** from the old home's town to the new one. This is a locked trip:
   - Calories only train Agility, and the queue is paused.
   - The player can't do anything else until the move is completed or cancelled.
4. **The old home stays in place, and stays the respawn point, until arrival.**
5. **On arrival** the home is rebuilt exactly as it was, with every wing and piece of furniture.
   No new materials or work are needed.
6. **Cancelling** refunds the fee in full, and the home stays where it was. You still have to
   finish travelling somewhere: back to the start, on to the planned town, or to any other
   location. Normal play resumes on arrival.

**Wings and furniture** are built inside the home. *Proposed list:*

| Addition | Effect |
|---|---|
| Storage wing | **More inventory slots, carried everywhere** (+4 per tier, section 8) |
| Workshop | Home versions of stations (furnace, anvil, workbench...) |
| Kitchen | Range, plus a lower burn chance |
| Bedroom | Faster HP regen when respawning or resting at home |
| Garden | Farming patches |
| Study / altar | Alchemy lab / enchanting altar |
| Trophy room | Cosmetic, shows rare drops |

### 5.3 Local facilities

- Processing stations built **outside towns**, for example a furnace by the Ironvale coal.
- Each location holds a limited number, using the build units and Construction-level footprints
  from section 11.
- **Facility quality** comes from the materials used, roughly the plank, nail and stone tier.
  Higher quality:
  - **Unlocks higher-tier recipes.** For example, a basic clay furnace smelts only up to iron.
  - **Lowers failure rates** (section 5.7).
  - It does *not* speed anything up; speed comes from tools and levels.
- Town stations have a fixed quality per town. Bigger towns have better stations.
- **Replacing** a facility needs the new facility's materials. The old one is torn down first:
  - Tearing down returns part of its materials, more at higher Construction level.
  - It does **not** reduce the work needed for the new one.
- Facilities have upkeep (section 13). Upkeep applies to home structures too.

### 5.4 Town improvements

- These will mostly be tied to **quests**.
- The player supplies the materials and the work, and gets paid in coins and/or **functional
  rewards**, for example a new station in town, a shortcut, or a cheaper home lot.

### 5.5 Coins

Coins are the currency. Gold stays a mined and smelted decorative material. Coins come from:

- **Selling items** to shops.
- **Enemy drops.**
- **Town improvement payments.**
- **Some quest rewards.**

They pay for home lots, moving fees and shop purchases.

### 5.6 Shops

- Towns have different **shop types**. Each shop sells and buys its own category:

| Shop | Sells / buys |
|---|---|
| General store | Basic tools, supplies, arrows, buys most items |
| Smithy | Metal tools, weapons, armor, bars, nails |
| Bakery | Food |
| Bar | Food and drinks (small buffs) |
| *More later* | Fletcher, tanner, apothecary... |

- Each shop has a **tier** that caps the quality it stocks. Tiers generally **rise the farther a
  town is from Ashford**.
- **Later:** an "investment" or a quest can raise a shop's stock by a tier or two.
- Shops sell for more than they buy: they buy at 40% of an item's value.
- **Item values:** raw items are set by hand. Anything made is worth 1.2× its inputs, carried
  through the recipe chain. Scrap is worth 40% of its bar.
- **v1 shops:**
  - Ashford: general store, smithy and bakery, all tier 1.
  - Millbrook: general store, bakery and bar, all tier 2.
  - Kestrel Harbor: all four, tier 4.
- **v1 town station quality:**
  - Ashford: 2 (up to iron).
  - Millbrook and the Ironvale camp furnace: 3.
  - Kestrel Harbor: 6–8, a stand-in so endgame recipes are possible until players can build
    their own facilities.

### 5.7 Production failure

**Every production recipe can fail.** That covers cooking, smelting, smithing, crafting, alchemy
and enchanting.

```
fail = base − 2.5% × (skill level − recipe level) − 5% × (station quality − recipe tier)
```

- Base is about 45%. The chance never goes below 0%.
- A station below the recipe's tier can't attempt it at all.
- Recipes done by hand (no station) are neutral: no station bonus or penalty.
- A campfire counts as a station 2 tiers below the recipe (+10% failure).

**What a failure leaves behind**

- **Metal:** scrap.
  - A failed smelt gives 1 scrap of that metal.
  - A failed smithing job gives scrap worth about two-thirds of the bars it used:
    `round(bars × 1.33)`. For example, a 3-bar item gives 4 scrap.
  - **2 scrap smelts into 1 bar** of the same metal (no coal or other ingredients), so a failed
    3-bar item gets back 2 bars.
- **Cooking:** burnt food, as now.
- **Other crafts** leave a minor byproduct or nothing, decided per recipe. For example, a failed
  bow could leave splintered wood (campfire fuel), and failed leatherwork could leave leather scraps.

### 5.8 Implementation values (v1)

**Projects**

- Building is a project. Materials are taken when work starts, and the work, measured in
  Construction XP, can span many syncs.
- Builds can be selected or queued like any job.

**House**

- Needs Construction 1: 20 scrapwood planks, 15 bronze nails and 10 clay.
- Takes 300 work and 4 space.

**Wings**

- Six wings, each with tiers I–IV:
  - Storage (+4 slots per tier).
  - Workshop (furnace, anvil and workbench).
  - Kitchen (range).
  - Bedroom (+50% HP regen per tier at home).
  - Study (alchemy lab).
  - Altar room (enchanting altar).
- Each wing takes 2 space. Tiers need Construction 10, 35, 60 and 85, and take 300 × tier² work.

**Facilities**

- Every station type, in Rough, Sturdy, Fine and Masterwork tiers (quality 2, 4, 6 and 8).
- Tiers need Construction 5, 30, 55 and 80, and take 200 × tier² work.
- Each facility takes 3 space.
- Outside towns there are 6 units of space per location.

**Tier materials**

| Tier | Planks | Nails | Extras |
|---|---|---|---|
| I | Cedar | Bronze | Clay |
| II | Teak | Steel | Stone blocks |
| III | Maple | Mithral | Stone blocks, gold bars |
| IV | Bloodwood | Draconium | Stone blocks, gold bars, silk cloth |

The Workshop costs double.

**Lot sizes**

- Ashford 12, Millbrook 10, Kestrel Harbor 16.

**Material sources**

- Scrapwood planks can be sawn by hand; other planks need a sawmill.
- Clay pits are in Brindle Hollow and Millbrook.
- Stone quarries are in Ironvale and Ember Peaks.
- Gold is in Ember Peaks.
- Cloth is woven from flax, and silk cloth from spidersilk.

**Upkeep and teardown**

- Structures lose 1% condition per 200 effort.
- Below 50% condition, a structure is weakened: its stations work one quality tier lower, and its
  storage and bedroom bonuses are halved.
- At 0% it is ruined and stops working.
- A repair costs 25% of the materials and 25% of the work.
- Teardown returns `20% + 0.5% × Construction level` of the materials, up to 70%.

### 5.9 Later ideas

- Trail markers and shortcuts that shorten travel between connected locations (need an Agility level).

---

## 6. Skilling notes

- **Farming** runs on real time. Planting, tending and harvesting cost calories (actions), but crops
  grow over real hours. Plots are at certain locations, or built with Construction. Seeds come from
  Foraging and Hunting drops.
- **Hunting** yields food (Cooking), hides (Crafting) and feathers (arrows).
- **Foraging** yields herbs (Alchemy), berries and mushrooms (Cooking and Alchemy), flax (Crafting
  bowstrings) and seeds (Farming).
- **Enchanting** adds bonuses to gear and jewelry using gems (Mining) and reagents (Alchemy).
  Example bonuses: + accuracy, + yield for one skill, + evasion, + travel XP.
- **Ranged supply chain:**
  - Logs become bows (Crafting).
  - Logs and feathers become arrow shafts.
  - Bars become arrowheads (Smithing).
  - Flax becomes bowstrings (Crafting).

---

## 7. Arrows

Every shot uses one arrow. Some arrows break; the rest are recovered at the end of each simulated
fight chunk.

```
break chance = material base × (1 − Ranged / 200) × armor factor
armor factor = 1 + enemyArmor / (enemyArmor + 200)   on a hit
             = 1.0                                   on a miss
```

| Arrow material | Base break chance |
|---|---|
| Bronze | 40% |
| Iron | 35% |
| Steel | 30% |
| Higher tiers | −5% per tier (floor 10%) |

- At Ranged 99, break chances are roughly halved.
- Hitting heavily armored enemies breaks up to about twice as many arrows.
- **Out of arrows:** the same as any activity running out of inputs. The player falls back to the auto activity.

---

## 8. Inventory, bank and ground items

| Store | Capacity | Notes |
|---|---|---|
| **Inventory** | **16 slots** to start | Each item type uses one slot and stacks infinitely. Equipped gear uses no slots. |
| **Storehouse** (Construction) | +4 slots per storehouse tier | Raises the inventory limit everywhere, not just where it's built. |
| **Bank** | Unlimited | Only at bank locations (towns). Deposit and withdraw by hand. |
| **Ground** | Unlimited | Holds overflow for **24 real-time hours** at that location, then the items disappear. |

**When a new item type needs a slot and the inventory is full:**

1. At a bank location, the items **overflow into the bank** automatically.
2. Anywhere else, they **drop on the ground** at that location. The player can pick them up there
   within 24 hours.
3. Stacks already in the inventory always grow; only new item types need a slot.

---

## 9. Gear sources

| Source | What |
|---|---|
| Smithing / Crafting | Most gear: the full standard tier ladder of weapons, armor, tools, bows and arrows |
| Enemy drops (common) | Materials, plus craftable gear at a low rate, which skips crafting it |
| Enemy drops (rare) / quests | **Unique gear** that can't be crafted |

- Every enemy gets a drop table with weighted entries in three bands: always (bones, hides),
  common (materials, low-tier gear) and rare (uniques).
- Quests are a future system. For now, uniques are tagged by source so quests can award some later.

---

## 10. Alchemy, potions and buffs

**Ingredients** come from Foraging (herbs), monster drops (secondaries), or both. Every potion uses
an herb plus a secondary or a second herb, plus an empty vial. Vials are sold at general stores.

**Herbs**

| Herb | Foraging level | Where |
|---|---|---|
| Bramblecap | 1 | Brindle Hollow |
| Sunleaf | 5 | Millbrook |
| Silverthistle | 20 | Ironvale |
| Riverreed | 30 | Kestrel Harbor |
| Frostbloom | 45 | Ember Peaks |
| Emberroot | 60 | Ember Peaks |
| Duskpetal | 75 | Dragon's Maw |
| Voidmoss | 88 | Dragon's Maw |

**Secondaries**

| Secondary | Source |
|---|---|
| Rat tail | Giant rats |
| Goblin tooth | Goblins |
| Smoke powder | Bandit archers |
| Spider venom | Giant spiders |
| Dragon scale | Young dragons |
| Demon ichor | Lesser demons |
| Bones, feathers, gold ore | Existing sources |

**Potions**

All last a set amount of effort (`active kcal + resting kcal / 10`).

| Potion | Alchemy | Ingredients | Effect | Effort |
|---|---|---|---|---|
| Forager's draught | 1 | Bramblecap | +10% gathering XP | 300 |
| Strength potion | 5 | Sunleaf, rat tail | +3 Strength | 300 |
| Attack potion | 10 | Sunleaf, goblin tooth | +3 Attack | 300 |
| Stride tonic | 15 | Sunleaf, 3 feathers | +20% travel distance | 400 |
| Defense potion | 20 | Silverthistle, 2 bones | +3 Defense | 300 |
| Artisan's brew | 25 | Silverthistle, sunleaf | +10% processing XP | 500 |
| Ranger's draught | 30 | Riverreed, smoke powder | +4 Ranged | 400 |
| Prospector's elixir | 40 | Frostbloom, gold ore | +20% gathering XP | 600 |
| Warrior's draught | 50 | Frostbloom, spider venom | +6 Attack, +6 Strength | 500 |
| Fortitude elixir | 60 | Emberroot, dragon scale | +6 Defense, +3 Agility | 500 |
| Wanderer's elixir | 70 | Duskpetal, emberroot | +50% travel distance | 1,000 |
| Dragonfire draught | 75 | Duskpetal, dragon scale | +8 Ranged, +6 Strength | 600 |
| Demon's fury | 85 | Voidmoss, demon ichor | +8 Attack, +8 Strength, −4 Defense | 600 |

**Rules**

- **Groups:** potions in the same group replace each other and refresh the duration (for
  example, Forager's draught and Prospector's elixir). Different groups stack.
- **Level boosts** add to effective combat levels, like armor bonuses.
- **XP boosts** multiply the XP your calories earn for every skill in that category.
- **Travel boosts** stretch real distance moved. The welcome-back summary still shows the real distance.
- **Where to brew:** at an alchemy lab (Ashford quality 2, Millbrook 3, Kestrel Harbor 6, or a home
  Study). Tier 0–1 potions can also be brewed over a campfire.
- A failed brew loses the ingredients but keeps the vial.
- Potions are drunk from the Items tab. Active effects and the effort left on each show on the status card.

**Tanning oil** (Alchemy 25: riverreed, 2 bones, vial) completes the hide ladder:

- Leather + tanning oil → tough leather (tannery, Crafting 25).
- Tough leather + 5 iron nails → studded leather (workbench, Crafting 35).

---

## 11. Construction capacity

Each location has a fixed number of **build units**, and every structure has a footprint in units.
At Construction thresholds, the player builds more efficiently, so the same location fits more:

| Construction level | Footprint |
|---|---|
| 1 | ×1.0 |
| 25 | ×0.85 |
| 50 | ×0.7 |
| 75 | ×0.6 |
| 99 | ×0.5 |

- Footprints round up. A smaller location might fit two structures at level 1 and four at level 99.
- Structures already built shrink when you reach a threshold, which frees space right away.

---

## 12. Job queue

The player can queue jobs, for example "Mine 100 copper → Smelt all bronze → Cook all bluegill".

- **Total level** (the sum of all skill levels) sets the queue size. A new character has a total
  of 27, because Health starts at 10.
- Slots: 2 to start, +1 per 100 total levels above 27, up to a maximum of **16** at total 1,427
  (out of a possible 1,782).

| Total level | Queue slots |
|---|---|
| 27 | 2 |
| 127 | 3 |
| 527 | 7 |
| 1,027 | 12 |
| 1,427+ | 16 |

**How jobs run**

- A job is an activity or recipe plus a quantity: a number, or "until inputs run out".
- Jobs run in order.
- If a job can't run here (wrong location, no station, no inputs, level too low), it's **skipped,
  not deleted**. The queue moves on, and the skipped job runs later when it becomes possible.
- With nothing runnable, calories go to the auto activity (the lowest skill).
- Travel stays separate from the queue. Calories while travelling always train Agility.

### 12.1 Planning ahead while travelling

So a walk or run never has to stop to set up the queue:

- While travelling to a place the player **has visited**, the World tab shows **"When you arrive at
  X"** with that place's resources, enemies and recipes (by its stations), judged as of arrival.
  Queue and Do work from there.
- A place never visited shows only that it's unknown. Jobs already queued still run there if they can.
- **Queued jobs** run the moment the player arrives, with any calories left over from the same sync.
  The Queue tab shows which job will run first on arrival and which will be skipped there.
- **A selection** (Do) made on the way is kept on arrival. A selection that can't run at the
  destination (for example one left over from before leaving) falls back to auto.
- Starting a new trip still clears the selection. Changing course keeps the queue; anything that
  doesn't fit the new destination is skipped as usual.

---

## 13. Building upkeep

**Gear never wears out.** Constructed buildings do need upkeep.

- Each structure has a **condition** from 100% to 0%.
- Condition decays with **effort earned anywhere**, not with real time. Losing condition requires
  playing, so vacations and sick days never punish the player.
- Starting rate: −1% condition per 200 effort. That's about 5% for a 1,000-active-kcal day, so a
  structure goes about 20 active days between full repairs.
- **Repair** is a job (it can be queued). It costs a fraction of the original build materials and
  gives Construction XP, which keeps ongoing demand for planks, stone and bars.

| Condition | Effect |
|---|---|
| 50–100% | Full effect |
| 1–49% | Weakened: half the bonus, and stations work 25% slower |
| 0% | **Ruined:** inactive, but never destroyed. Repairing it restores it. |

- A ruined respawn camp is skipped; you respawn at the next valid point, or the starting town.
- A ruined storehouse can't remove slots that are already in use, but no new item types can be
  added until it's repaired.

---

## 14. Banks and world

- About **every other town has a bank**. The starting town (Ashford) always has one.
- Bank locations are a flag in the location data.
- The game is **single-player only**, so ground items are always the player's own.

---

## 15. Tutorial quests (v1)

A short chain that teaches the core loop. Steps finish on their own when their condition is met.
Each completed quest starts the next one.

| # | Quest | Complete when | Reward | Teaches |
|---|---|---|---|---|
| 1 | Getting Started | Health Connect linked and the first sync done | 10 shrimp, 25 coins | Setup |
| 2 | Off the Beaten Path | Arrive at Brindle Hollow (~0.5 mi) | 50 Agility XP | Travel, Agility |
| 3 | Rock Solid | Gain 10 copper ore and 10 tin ore | 10 raw shrimp | Gathering, auto activity |
| 4 | Fire It Up | Gain 5 scrapwood logs, then cook 5 shrimp | 50 Cooking XP | Campfire processing |
| 5 | Pest Control | Defeat 5 giant rats | Scrapwood shortbow, 50 bronze arrows, 50 coins | Combat, styles, food |
| 6 | Safe Keeping | Return to Ashford, then deposit anything | 100 coins | Inventory limits, bank |
| 7 | Plan Ahead | Have 2 jobs queued | 50 Smithing XP | Job queue |
| 8 | **Hot Metal** | Smith a **bronze pickaxe and bronze axe** | 200 coins, 100 Smithing XP | Smelting, smithing, failure/scrap |

**Starting state and rules**

- The player starts with wooden tools: a wooden pickaxe, axe and sword.

**Implementation**

- Quests are data (`Quests.kt`). Each quest has steps, each step has one condition, and each quest
  has a reward and a pointer to the next quest.
- **Conditions:**
  - State checks: `HealthLinked`, `AtLocation`, `BankNotEmpty`, `QueueSize`.
  - Counters, which only count what happens while that step is active: `Gain` (items) and
    `Defeat` (kills).
- **Rewards** never count toward the next quest.
- **Later questlines** (including town improvements, section 5.4) only need new data. Adding a
  condition type means adding one `when` branch.

---

## 16. Welcome-back summary

When the app opens and at least **8 hours** have passed since it was last open, the player sees a
summary of everything since that last open. Only non-empty sections are shown.

| Section | Contents |
|---|---|
| Calories | Total burned, with the active portion |
| Distance | Distance travelled, trips completed and arrivals |
| Experience | XP per skill, plus any levels gained |
| Items | Everything collected, including items that **overflowed to the ground**. Ground items show which location they're at and how long until they disappear. |

**Implementation:** keep a "since last seen" accumulator in the save. Every sync adds to it, whether
in the foreground or the background. Opening the app shows the summary and then resets the accumulator.

---

## 17. Map: the world of Hilonde

The placeholder map is being replaced by **Hilonde**, built from a hex map with an existing road network.

### 17.1 Route graph

- Locations are connected by **routes** (graph edges). Each route lists how many hexes of each
  terrain it crosses.
- Routes are the **same in both directions** (no elevation). Each route is listed once.
- **Source data:** `world/hilonde_routes.csv`, with the columns
  `from,to,road,plains,forest,hills,mountains,jungle,desert,swamp`. Blank cells count as 0.
- **Scale:** 1 hex = 5 miles in the world = **100 m of real walking** for a road hex.
- **Terrain cost** per hex, relative to road (starting values):

| Road | Plains | Forest | Hills | Desert | Jungle | Swamp | Mountains |
|---|---|---|---|---|---|---|---|
| 1.0 | 1.25 | 1.5 | 1.75 | 1.75 | 2.0 | 2.0 | 2.5 |

`walk meters = 100 × Σ(hexes × terrain cost)`. For example, Llano → Twilight Vale (7R, 2P, 3F)
is 7 + 2.5 + 4.5 = 14 road-hex equivalents, or 1.4 km.

**Generating the game data:** after editing the spreadsheet and exporting the CSV, run
`python world\generate_world.py` and rebuild. It writes `HilondeRoutes.kt` (don't edit that file by
hand). It refuses to run on missing names, bad numbers, conflicting duplicates, or places that can't
be reached from Llano.

**Agility limits route length:** `max route = 12 + 95 × ((Agility − 1) / 89)^1.5` road-hexes.

| Agility | 1 | 8 | 10 | 20 | 25 | 30 | 50 | 70 | 90 |
|---|---|---|---|---|---|---|---|---|---|
| Longest route (hexes) | 12 | 14 | 15 | 21 | 25 | 30 | 51 | 77 | 107 (all) |
| Places reachable from Llano | 8 | — | 21 | 33 | 66 | 69 (all) | all | all | all |

Every place can be reached from Llano using routes of 26 hexes or less, so the limit doesn't lock
anyone out of a region; it gates the long **shortcut** routes. Region gates (terrain or location
requirements) could be layered on later.

### 17.2 Travel and discovery

- **The player can only travel along a route from where they are**, to a directly connected
  location. There's no automatic routing through multiple stops. Seeing only nearby places keeps
  the list short and makes exploring feel like discovering the world.
- **Llano** is the starting location.
- **No unlocks:** progression is gated by level requirements on resources, enemies and stations.

### 17.3 World atlas

A reference of every location the player has **discovered**. For each:

- Its **amenities** (bank, shops, stations, lot) and **resources** (gathering, enemies), with level ranges.
- The **route there from where the player is**: the stops along the way and the total length. This
  is for reference only; the player still travels one route at a time.
- **Search and filter** by resource or amenity (for example "where can I mine iron?" or "nearest bank").

### 17.4 Location content

What each location holds lives in `world/hilonde_content.csv`, one row per location:

| Column | Meaning |
|---|---|
| location | Name exactly as in `hilonde_routes.csv` (case and spacing don't matter) |
| town | `yes` for towns (home lots, no facilities) |
| bank | `yes` if there's a bank |
| lot_units | Towns: home lot size in build units (required for towns) |
| build_units | Outside towns: space for facilities; blank = default (6) |
| shops | `general:1; smithy:2` (type:tier, tier 1-4) |
| stations | `furnace:2; anvil:2` (station:quality, quality 1-8) |
| gathering | Resource ids, `copper_rock; tin_rock` |
| enemies | Enemy ids, `goblin; giant_rat` |
| description | Free text |

Workflow: edit `hilonde_content.csv` (Excel is fine; save as CSV), run `python world/generate_world.py`,
then build and run the unit tests. The generator checks names, shop/station types and levels, and
every id against `content_catalog.csv`, and writes `HilondeContent.kt`.

Two read-only references are rewritten every time the unit tests run (`ContentReportTest`):
- `hilonde_content_current.csv`: what the game holds now, with names and levels spelled out.
- `content_catalog.csv`: every id that can go in the gathering/enemies columns (with skill, level,
  yields and where it's placed now), plus the station and shop types.

The starting content is the old placeholder map's, moved onto Hilonde locations at similar distances
(Ashford to Llano, Brindle Hollow to Qadu March, Millbrook to Waltin Stronghold, Ironvale to Twilight
Vale, Kestrel Harbor to Imperial City of Gabrycg, Ember Peaks to Nulbundush Mountains, Dragon's Maw
to Mountains of Madness). Every other location starts empty.

Location names come from the CSV, auto-capitalized until the formatting pass.

### 17.5 Discovery and mid-trip changes

- **Discovered:** a visited location is fully discovered. Its neighbors are **known**, showing their
  name and route in the atlas and the travel list, with amenities and resources hidden until visited.
- **Atlas routes through undiscovered places:** undecided. Option A shows them as "???"; option B
  leaves them out (only routes through discovered places). Both will be built behind a developer
  toggle so they can be compared in testing.
- **Changing destination mid-trip:** the player can pick any location reachable from the trip's
  **starting point**. Distance already walked counts toward the new route, which puts the app's
  intent ahead of realism.
  - If the distance already walked is at least the new route's length, the player arrives right away.
  - Turning back to the starting point works as now: the walk back equals the distance covered so far.

---

### 17.6 World shape and future connections

- **Hilonde is a torus.** The map wraps east to west (about 200 hexes around), and the ice fields at
  the top and bottom join through an ice field that never sees the sun.
- **The populated half** holds Llano and the strongholds, cities and citadels. **The sparse half**
  around Baford, City of Gardens, is wilder: forests, jungles, deserts and wastes.
- **Routes follow the most likely adventuring path, not the shortest one.** They prefer a road if it
  only adds a couple of hexes, so route lengths run longer than straight-line distances.
- **The Mountains of Madness** are a largely impassable range, crossed only by a few winding paths
  (the spiralling roads).
- **Ports (future):** paid sea passage, probably unlocked by quests. Ports add routes to today's
  dead ends and to places not yet connected at all. On the map these include the Ruins of Ileyng
  Tower, Sahyrst Keep, Stawich, Lytcey Tower, the Stronghold of Eternal Night and Tatun.
  - A sea route would be a new route type (a fare instead of an Agility limit, maybe a different
    pace). It's left out of `hilonde_routes.csv` until it's designed.
- **Fey crossing (future, quest-locked):** a special fey connection between Twilight Vale and the
  woods around Lytcey Tower. Always gated by a quest, never by Agility or coins. Like ports, it's a
  special route type kept out of the CSV until designed.

---

## 18. Weekly goals

Two weekly goals, each with bonus rewards:

| Goal | Measures | Target |
|---|---|---|
| Distance | Real distance travelled during the week | *TBD* |
| Calories | Active calories (or effort) during the week | *TBD* |

**Still to decide:**

- Targets: fixed, chosen by the player, or adaptive (for example 110% of the player's recent
  4-week average)?
- When the week resets. The default is Monday 00:00 local time.
- Rewards: XP bonuses, rare materials, cosmetic items, or a streak bonus for consecutive weeks hit?
- Should logged stationary cardio count toward the distance goal, using the same 80 m/min conversion?

---

## 19. Materials and metal tiers

Ten tiers. Wood is the starting tier, and the tutorial's goal is to get the player to bronze.

| # | Material | Ore level (Mining) | Bar recipe | Smelt / smith level | Equip level | Tool multiplier |
|---|---|---|---|---|---|---|
| 0 | Wood | n/a (Crafting 1, from logs) | n/a | n/a | 1 | ×1.00 |
| 1 | Bronze | 1 (copper, tin) | 1 copper + 1 tin | 1 | 1 | ×1.10 |
| 2 | Iron | 15 | 1 iron ore | 15 | 5 | ×1.20 |
| 3 | Steel | 15 iron + 30 coal | 1 iron + 1 coal | 30 | 10 | ×1.35 |
| 4 | Orichalcum | 40 | 1 orichalcum + 2 coal | 40 | 20 | ×1.50 |
| 5 | Mithral | 55 | 1 mithral + 4 coal | 50 | 30 | ×1.70 |
| 6 | Adamantine | 70 | 1 adamantine + 6 coal | 70 | 40 | ×1.90 |
| 7 | Draconium | 80 | 1 draconium + 8 coal | 80 | 60 | ×2.20 |
| 8a | **Demonite** | 90 | 1 demonite + 8 coal + *demon ichor* (combat drop) | 90 | 75 | ×2.50 |
| 8b | **Aetherite** | 90 | 1 aetherite + 8 coal + *aether shard* (Enchanting) | 90 | 75 | ×2.50 |

**How to read the table**

- **Ore level:** the Mining level needed to mine the ore.
- **Smelt / smith level:** the Smithing level needed to make bars, and the base level for items.
- **Equip level:** the level needed in the matching skill to use the tool or weapon: Mining for a
  pickaxe, Attack for a sword, Defense for armor.
- **Tool multiplier:** applies to both XP and material yield (section 1). Wood is now the baseline,
  so the "1,000 active kcal → level 15" calibration uses **wooden** tools.
- Weapon and armor stats scale off the same tier index. Exact stat values come later, with the
  combat simulator.

**Rising coal costs**

- Coal makes Mining matter for the whole game, not just the next ore.
- It also gives a reason to build a furnace near the coal (Construction).

**Item level offsets**

Each item requires the tier's smithing level plus an offset. **Bronze items have no offset:** every bronze item is level 1, so the tutorial can end with bronze tools.

| Item | Offset | Bars |
|---|---|---|
| Arrowheads, nails | +0 | 1 (makes a batch) |
| Axe, pickaxe | +1 | 1 |
| Sword | +2 | 1 |
| Shield | +4 | 2 |
| Helmet | +6 | 2 |
| Legs | +8 | 3 |
| Body | +10 | 5 |

**Endgame split: Demonite vs. Aetherite**

Both are the same tier and level, and both are **sidegrades** with different strengths. Each needs
a component from a different part of the game:

| | Demonite | Aetherite |
|---|---|---|
| Extra component | Demon ichor (dropped by demon enemies) | Aether shard (made with Enchanting) |
| **Weapons** | Favor **Strength**: higher power (max hit) and armor penetration | Favor **Attack**: higher accuracy and minimum hit |
| **Armor** | **+Strength and +Attack, −Defense** | **+Agility** (dodge and attack speed) |
| **Tools** | Chance to **process as you gather** | Chance to **double the yield** |

**Armor bonuses**

- Armor bonuses are boosts to the skill's *effective* level, used in the combat formulas.
- Starting values for a full set:
  - Demonite: +8 Strength, +8 Attack, −12 Defense.
  - Aetherite: +12 Agility.
- Each piece gives a share of the set total, weighted by its bar count.

**Demonite tools: auto-processing**

- Each gathering action has a **15% chance** to also turn its output into the processed product.
- Examples: ore becomes a bar while mining, a log becomes a plank while chopping, a fish is cooked
  while fishing.
- The player must meet the processing skill's level for that recipe. Any other ingredients (coal,
  the second bronze ore) are taken from the inventory. If they're missing, the item stays raw.
- Both skills get XP: the gathering skill as normal, and the processing skill for the auto-processed item.

**Aetherite tools: double yield**

- Each gathering action has a **15% chance** to give double the items.
- This doesn't add XP. Aetherite is the yield option; demonite is the cross-skill option.

**Gemstones**

Each metal deposit has a **2% chance per ore** to also yield its gem. Coal, stone and gold don't
yield gems. Gems are set aside for Enchanting and jewelry.

| Deposit | Gem |
|---|---|
| Copper, tin | Amethyst |
| Iron | Ruby |
| Orichalcum | Topaz |
| Mithral | Sapphire |
| Adamantine | Emerald |
| Draconium | Diamond |
| Demonite | Black diamond |
| Aetherite | Brilliant diamond |

**Unique gear** (section 9) sits alongside these ladders, from drops and quests. It isn't part of them.

---

## 20. Bows (wood ladder)

Bows are made with **Crafting** from logs and bowstrings (flax, from Foraging). Each wood tier lines
up with a metal tier, so arrows and bows progress together.

| # | Wood | Woodcutting level | Crafting level | Ranged equip level | Same tier as |
|---|---|---|---|---|---|
| 0 | Scrapwood | 1 | 1 | 1 | Wood |
| 1 | Cedar | 10 | 5 | 1 | Bronze |
| 2 | Fir | 20 | 15 | 5 | Iron |
| 3 | Teak | 30 | 25 | 10 | Steel |
| 4 | Oak | 40 | 35 | 20 | Orichalcum |
| 5 | Maple | 50 | 45 | 30 | Mithral |
| 6 | Hickory | 60 | 55 | 40 | Adamantine |
| 7 | Bloodwood | 75 | 70 | 60 | Draconium |
| 8 | Ebony | 90 | 85 | 75 | Demonite / Aetherite |

- Scrapwood is the starter wood. It comes from deadfall and small trees anywhere.
- Each wood's logs also make axe handles, arrow shafts, planks (Construction) and campfire fuel.
  Higher woods burn longer, so one log lasts for more actions.

---

## 21. Leather armor (hide ladder)

Leather armor is made with **Crafting**. It's the ranged armor line: lighter, with smaller Defense
bonuses than metal, but **no penalty to ranged accuracy or Agility**. Heavy metal armor could later
carry a small ranged-accuracy penalty, so the choice matters.

| # | Material | Source | Crafting level | Defense equip level |
|---|---|---|---|---|
| 0 | Fur | Hunting small game (rabbits, foxes) | 1 | 1 |
| 1 | Hide | Hunting and combat (cows, deer) | 5 | 1 |
| 2 | Leather | Hide tanned at a tannery (station) | 15 | 5 |
| 3 | Tough leather | Leather hardened with oil (Alchemy) | 25 | 10 |
| 4 | Studded leather | Tough leather + metal studs (Smithing, bronze or better) | 35 | 20 |
| 5 | Spidersilk | Giant spiders (Hunting or combat) | 50 | 35 |
| 6 | Dragonhide | Dragons (combat) | 70 | 55 |
| 7 | Demonskin | Demons (combat) | 85 | 75 |

- The hide ladder has eight tiers, one fewer than metal, so its equip levels are spaced on their own.
- Most tiers need **another skill**: Alchemy, Smithing, Hunting or combat. That fits the goal that no
  skill is self-sufficient.

---

## 22. Leather decisions

- **Demonskin** gets a ranged twist on demonite's pattern. A full set gives **+8 Ranged, +8 Strength
  and −12 Defense** (effective levels, split across pieces like metal armor).
- **No aether leather for now.** The ladder could take an aether counterpart later (for example,
  "aethersilk" with +Agility) without changing anything else.
- **Tannery:** it's a station found in some towns, and it can also be built with Construction.

---

## 23. Fishing

Fish live in four kinds of water. Each location's fishing spots show what water is nearby (a pond
by Llano, a river at Waltin Stronghold, the sea at the Imperial City). A spot is one fish in one kind
of water, with id `water_fish` (for example `pond_bluegill`, `lake_perch`), placed through
`world/hilonde_content.csv` like any other resource.

| Fish | Pond | Lake | River | Ocean |
|---|---|---|---|---|
| Lower tier | bluegill 1, sunfish 5, perch 10 | perch 1, cichlid 7, crappie 14 | shad 1, loach 8, smallmouth 15 | shrimp 1, cod 10, tilapia 20 |
| Mid tier | bullhead 18, catfish 26, smallmouth 34 | catfish 22, largemouth 30, trout 38 | largemouth 25, trout 33, salmon 42 | eel 30, sea bass 40, tuna 50 |
| Upper tier | piranha 45, pike 55, walleye 65 | pike 50, walleye 60 | walleye 55, sturgeon 70, paddlefish 85 | swordfish 62, shark 76, marlin 90 |

- **The same fish can be easier in one water than another** (perch is level 1 in a lake, 10 in a
  pond). The fish itself (food, value, cooking level) is set by the lowest level it can be caught at
  anywhere, so knowing where to fish is worth something.
- **Derived from that level:** heals 3 + level/5 (marlin 21), Fishing XP 12 + 1.5 × level per catch,
  Cooking XP 30 + 2 × level, cooking station tier (level + 5)/12. Fish under level 20 can be cooked
  on a campfire.
- **Failure: carp.** A failed catch lands a carp instead: it can't be cooked and sells for 1 coin.
  Fishing XP is still earned. The chance is 35% at the spot's level, dropping 1.5% per level over it,
  and never below 5% (reached 20 levels over). Tuning is in `Balance` (`GATHER_FAIL_*`); the same
  rule applies to any gathering spot given fail outputs.
- **Fishing tools:** none for now. Rods or nets could later work like pickaxes (tier gates and
  yield multipliers).
- **Placement (first pass, to tune):** 49 of 69 locations have fishing, estimated from the paper
  map. Ocean on the coasts, rivers along the drawn rivers, lakes in the vales, ponds in jungles,
  forests and plains. Deserts, wastes, mountains, crags and most fortresses have none. Fish tier
  follows route cost from Llano, so the low fish are near home and sturgeon, paddlefish, shark and
  marlin are on the far side (Baford, Tamba Jungle, Ironwood Jungle, Lionevrith). The tutorial uses
  bluegill in place of shrimp.

---

## 24. Button layout (setting)

Settings → "Show activities as: Lists / Buttons". Lists is the original collapsible layout;
Buttons replaces it on the World tab (and when planning ahead) with tappable icons:

- **Gather:** a button per skill with spots here (Fishing at Llano). Tap it for that skill's spots
  (bluegill, sunfish).
- **Fight:** combat style and settings, then the enemies.
- **Process:** a button per skill. Smithing and Crafting go a step further: tap the skill for its
  materials (Bronze, Iron, Cedar...), then a material for its recipes. Other skills go straight to
  recipes.
- **Build:** the builds.
- **Shops:** a button per shop, then its stock.
- **Travel** stays a list for now.

Skill, material and shop buttons show a ready/total count. Spot, enemy, recipe and build tiles are
rectangles: the icon, then your level / the required level (enemies show their level), then the
count and icon of each item one action uses. Tiles that can't be done are grayed out; the current
pick is outlined. Tapping a tile opens its details with Do and Queue. Tapping a picked button again
closes it.

**Icons** are PNGs in `res/drawable-nodpi`, found by name, so new art needs no code changes:
`skill_<skill>`, `item_<item id>` (spots and recipes use their first output's icon),
`activity_<id>` (overrides the item icon), `enemy_<id>`, `building_<id>`, `material_<name>`
(`material_bronze`, `material_flax_cloth`), `shop_<type>` (`shop_general`). Anything without an
icon shows the first few letters of its name, minus words its whole group shares ("Dagger" rather
than "Bronze dagger" under Bronze).
