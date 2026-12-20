package com.fitquest.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val NOW = 1_000_000_000_000L

class XpTableTest {
    @Test fun matchesOsrsCurve() {
        assertEquals(83L, XpTable.xpForLevel(2))
        assertEquals(2_411L, XpTable.xpForLevel(15))
        assertEquals(13_034_431L, XpTable.xpForLevel(99))
        assertEquals(15, XpTable.levelForXp(2_411.0))
        assertEquals(14, XpTable.levelForXp(2_410.9))
    }
}

class GameDataTest {
    @Test fun everyReferenceResolves() {
        GameData.activities.values.forEach { a ->
            (a.inputs.keys + a.outputs.map { it.itemId } + a.failOutputs.map { it.itemId }).forEach { id ->
                assertNotNull("${a.id} references unknown item $id", GameData.items[id])
            }
        }
        GameData.locations.values.forEach { loc ->
            loc.activityIds.forEach { assertNotNull("${loc.id} references unknown activity $it", GameData.activities[it]) }
        }
        GameData.starterGear.values.forEach { assertNotNull(GameData.equipment[it]) }
    }

    @Test fun everyLadderTierIsObtainableSomewhere() {
        val gatherable = GameData.locations.values.flatMap { it.activityIds }.toSet()
        listOf("copper", "tin", "iron", "coal", "orichalcum", "mithral", "adamantine", "draconium", "demonite", "aetherite")
            .forEach { assertTrue("$it rock missing from the map", "${it}_rock" in gatherable) }
        Wood.entries.forEach { assertTrue("${it.id} tree missing from the map", "${it.id}_tree" in gatherable) }
    }
}

class GameEngineTest {
    private val engine = GameEngine(Random(42))

    private fun at(locationId: String, select: String? = null, xp: Map<Skill, Double> = GameState.defaultXp()) =
        GameState(locationId = locationId, selectedActivityId = select, xp = xp, lastOpenedEpochMs = NOW)

    private fun withLevel(skill: Skill, level: Int) =
        GameState.defaultXp() + (skill to XpTable.xpForLevel(level).toDouble())

    // ---------------------------------------------------------------- calibration & gear

    @Test fun thousandActiveKcalWithWoodenToolsReachesLevel15() {
        val s = engine.applyEnergy(at("qadu_march", "copper_rock"), 1_000.0, 1_000.0, 0.0, NOW).state
        assertEquals(15, s.levelOf(Skill.MINING))
        assertEquals(137L, s.countOf("copper_ore")) // 2,411 xp / 17.5 per ore
    }

    @Test fun restingKcalEarnOneTenthOfActive() {
        val active = engine.applyEnergy(at("qadu_march", "copper_rock"), 300.0, 300.0, 0.0, NOW).state.xpOf(Skill.MINING)
        val resting = engine.applyEnergy(at("qadu_march", "copper_rock"), 300.0, 0.0, 0.0, NOW).state.xpOf(Skill.MINING)
        assertEquals(active / Balance.ACTIVE_MULTIPLIER, resting, 1e-9)
    }

    @Test fun betterToolsBoostXpAndYield() {
        val base = at("qadu_march", "copper_rock", withLevel(Skill.MINING, 10))
        val steel = base.copy(equipped = base.equipped + (EquipSlot.PICKAXE to "steel_pickaxe"))
        val a = engine.applyEnergy(base, 100.0, 100.0, 0.0, NOW).state
        val b = engine.applyEnergy(steel, 100.0, 100.0, 0.0, NOW).state
        val gainedA = a.xpOf(Skill.MINING) - base.xpOf(Skill.MINING)
        val gainedB = b.xpOf(Skill.MINING) - base.xpOf(Skill.MINING)
        assertEquals(gainedA * 1.35, gainedB, 1e-6)
        assertTrue(b.countOf("copper_ore") > a.countOf("copper_ore"))
    }

    @Test fun woodenPickaxeCannotMineIron() {
        val s = at("twilight_vale", xp = withLevel(Skill.MINING, 20))
        val iron = GameData.activities.getValue("iron_rock")
        assertEquals("Needs a bronze or better pickaxe", GameRules.blocker(s, iron))
        val bronze = s.copy(equipped = s.equipped + (EquipSlot.PICKAXE to "bronze_pickaxe"))
        assertNull(GameRules.blocker(bronze, iron))
    }

    @Test fun aetheritePickaxeSometimesDoublesYield() {
        val base = at("qadu_march", "copper_rock", withLevel(Skill.MINING, 80))
        val aeth = base.copy(equipped = base.equipped + (EquipSlot.PICKAXE to "aetherite_pickaxe"))
        val s = engine.applyEnergy(aeth, 2_000.0, 2_000.0, 0.0, NOW).state
        val actions = ((s.xpOf(Skill.MINING) - base.xpOf(Skill.MINING)) / 17.5).toLong()
        assertTrue(s.countOf("copper_ore") > actions) // some doubled
        assertTrue(s.countOf("copper_ore") < actions * 2)
    }

    @Test fun demonitePickaxeSmeltsWhileMining() {
        val xp = withLevel(Skill.MINING, 80) + (Skill.SMITHING to XpTable.xpForLevel(5).toDouble())
        val base = at("qadu_march", "copper_rock", xp)
        val demon = base.copy(
            equipped = base.equipped + (EquipSlot.PICKAXE to "demonite_pickaxe"),
            inventory = mapOf("tin_ore" to 1_000L),
        )
        val s = engine.applyEnergy(demon, 2_000.0, 2_000.0, 0.0, NOW).state
        assertTrue(s.countOf("bronze_bar") > 0)
        assertTrue(s.countOf("tin_ore") < 1_000L)
        assertTrue(s.xpOf(Skill.SMITHING) > xp.getValue(Skill.SMITHING))
    }

    // ---------------------------------------------------------------- processing, campfire, queue

    @Test fun cookingOnCampfireBurnsLogsAndStopsWhenFuelRunsOut() {
        // Brindle Hollow has no range: cooking falls back to a campfire.
        val s0 = at("qadu_march", xp = withLevel(Skill.COOKING, 40)).copy(
            inventory = mapOf("raw_shrimp" to 100L, "scrapwood_logs" to 2L), // 2 logs × 5 = 10 actions
            queue = listOf(Job("cook_shrimp", null)),
        )
        val s = engine.applyEnergy(s0, 1_000.0, 1_000.0, 0.0, NOW).state
        assertEquals(90L, s.countOf("raw_shrimp"))
        assertEquals(10L, s.countOf("shrimp")) // level 40: no burns
        assertEquals(0L, s.countOf("scrapwood_logs"))
        // Leftover calories flowed to auto (gathering) once the fire ran out.
        assertTrue(GameRules.plan(s)!!.jobIndex == null)
    }

    @Test fun queueRunsInOrderAndCompletesJobs() {
        val s0 = at("llano", xp = withLevel(Skill.SMITHING, 30)).copy( // high enough that nothing fails
            inventory = mapOf("copper_ore" to 5L, "tin_ore" to 5L),
            queue = listOf(Job("smelt_bronze", 3), Job("smith_bronze_pickaxe", 1)),
        )
        val r = engine.applyEnergy(s0, 1_000.0, 1_000.0, 0.0, NOW)
        val s = r.state
        assertEquals(2L, s.countOf("copper_ore"))
        assertEquals(2L, s.countOf("bronze_bar")) // 3 smelted, 1 smithed
        assertEquals(1L, s.countOf("bronze_pickaxe"))
        assertTrue(s.queue.isEmpty())
        assertEquals(2, r.events.count { it is GameEvent.JobComplete })
    }

    @Test fun jobsThatCantRunAreSkippedNotDeleted() {
        val s0 = at("qadu_march").copy(queue = listOf(Job("smelt_bronze", 5), Job("copper_rock", 3)))
        val s = engine.applyEnergy(s0, 100.0, 100.0, 0.0, NOW).state
        assertEquals(listOf("smelt_bronze"), s.queue.map { it.activityId }) // no furnace here: kept
        assertTrue(s.countOf("copper_ore") >= 3)
    }

    @Test fun queueSlotsGrowWithTotalLevel() {
        assertEquals(2, GameRules.queueSlots(GameState()))
        val maxed = GameState(xp = Skill.entries.associateWith { XpTable.xpForLevel(99).toDouble() })
        assertEquals(16, GameRules.queueSlots(maxed))
    }

    // ---------------------------------------------------------------- inventory routing

    @Test fun fullInventoryOverflowsToBankInTownAndGroundElsewhere() {
        val full = (1..16).associate { "filler_$it" to 1L }
        val town = at("llano", "pond_bluegill").copy(inventory = full)
        val t = engine.applyEnergy(town, 100.0, 100.0, 0.0, NOW).state
        assertTrue((t.bank["raw_bluegill"] ?: 0L) > 0)

        val wild = at("qadu_march", "copper_rock").copy(inventory = full)
        val w = engine.applyEnergy(wild, 100.0, 100.0, 0.0, NOW).state
        val dropped = w.ground.single()
        assertEquals("copper_ore", dropped.itemId)
        assertEquals(NOW + Balance.GROUND_ITEM_LIFETIME_MS, dropped.expiresAtEpochMs)
        assertTrue(w.sinceLastOpen.groundItems.containsKey("copper_ore"))

        // Expired ground items vanish on the next sync.
        val later = engine.applyEnergy(w.copy(selectedActivityId = null), 0.0, 0.0, 0.0, dropped.expiresAtEpochMs + 1)
        assertTrue(later.state.ground.isEmpty())
    }

    @Test fun equipSwapsGearThroughInventory() {
        val s0 = at("llano").copy(inventory = mapOf("bronze_pickaxe" to 1L))
        val s = engine.equip(s0, "bronze_pickaxe", NOW)
        assertEquals("bronze_pickaxe", s.equipped[EquipSlot.PICKAXE])
        assertEquals(1L, s.countOf("wooden_pickaxe"))
        assertEquals(0L, s.countOf("bronze_pickaxe"))
    }

    // ---------------------------------------------------------------- travel, health, summary

    @Test fun travelTrainsAgilityAndHealthThenArrives() {
        var s = engine.startTravel(GameState(), "qadu_march") // 10.5 road-hexes ≈ 1,050 m
        s = engine.applyEnergy(s, 50.0, 50.0, 400.0, NOW).state
        val agility = s.xpOf(Skill.AGILITY)
        assertTrue(agility > 0.0)
        assertEquals(GameState.defaultXp().getValue(Skill.HEALTH) + agility / 4, s.xpOf(Skill.HEALTH), 1e-6)

        val r = engine.applyEnergy(s, 100.0, 100.0, 762.0, NOW)
        assertNull(r.state.travel)
        assertEquals("qadu_march", r.state.locationId)
        assertTrue(r.events.any { it is GameEvent.Arrived })
    }


    @Test fun welcomeBackOnlyAfterEightHours() {
        val s = engine.applyEnergy(at("qadu_march", "copper_rock"), 500.0, 100.0, 1_000.0, NOW + 1).state
        val (_, early) = engine.openApp(s, NOW + 60_000)
        assertNull(early)
        val (reset, summary) = engine.openApp(s, NOW + Balance.WELCOME_BACK_AFTER_MS)
        assertNotNull(summary)
        assertEquals(500.0, summary!!.totalKcal, 1e-9)
        assertTrue(summary.items.containsKey("copper_ore"))
        assertTrue(reset.sinceLastOpen.isEmpty())
    }
}

class CombatTest {
    private val engine = GameEngine(Random(7))

    private fun at(locationId: String, enemy: String, xp: Map<Skill, Double> = GameState.defaultXp()) =
        GameState(locationId = locationId, selectedActivityId = enemy, xp = xp, lastOpenedEpochMs = NOW)

    @Test fun bronzeItemsHaveNoLevelOffset() {
        assertEquals(1, GameData.activities.getValue("smith_bronze_pickaxe").levelReq)
        assertEquals(1, GameData.activities.getValue("smith_bronze_platebody").levelReq)
        assertEquals(25, GameData.activities.getValue("smith_iron_platebody").levelReq) // iron 15 + body 10
    }

    @Test fun everyEnemyHasACombatActivityAndAHome() {
        val placed = GameData.locations.values.flatMap { it.activityIds }.toSet()
        GameData.enemies.keys.forEach { id ->
            assertEquals(ActivityKind.COMBAT, GameData.activities.getValue(id).kind)
            assertTrue("$id isn't placed anywhere", id in placed)
        }
    }

    @Test fun thousandActiveKcalOfCombatReachesLevel15WithFood() {
        val s0 = at("qadu_march", "giant_rat").copy(inventory = mapOf("shrimp" to 100L))
        val s = engine.applyEnergy(s0, 1_000.0, 1_000.0, 0.0, NOW).state
        assertEquals(15, s.levelOf(Skill.ATTACK)) // light style
        assertTrue(s.countOf("bones") > 50)       // roughly an hour of rat fighting
        assertTrue(s.currentHp > 0.0)
    }

    @Test fun heavyStyleTrainsStrengthAndFeedsHealth() {
        val s0 = engine.setCombatStyle(at("qadu_march", "goblin"), CombatStyle.HEAVY)
        val s = engine.applyEnergy(s0, 100.0, 100.0, 0.0, NOW).state
        val str = s.xpOf(Skill.STRENGTH)
        assertTrue(str > 0.0)
        // 1/3 of Strength XP, plus 2 XP per damage taken.
        assertTrue(s.xpOf(Skill.HEALTH) >= s0.xpOf(Skill.HEALTH) + str / 3 - 1e-6)
        assertTrue(s.countOf("bones") > 0)
    }

    @Test fun defeatWithRespawnSendsYouToTown() {
        val s0 = at("mountains_of_madness", "lesser_demon").copy(defeatOption = DefeatOption.RESPAWN)
        val r = engine.applyEnergy(s0, 500.0, 500.0, 0.0, NOW)
        assertTrue(r.events.any { it is GameEvent.Defeated })
        assertEquals("llano", r.state.locationId)
        assertEquals(0.0, r.state.hpMissing, 1e-9)
    }

    @Test fun defeatWithSkillingOptionBlocksCombatUntilHealed() {
        val s0 = at("mountains_of_madness", "lesser_demon")
        val s = engine.applyEnergy(s0, 500.0, 500.0, 0.0, NOW).state
        assertTrue(s.recovering)
        assertNull(s.selectedActivityId)
        assertEquals("Recovering after defeat", GameRules.blocker(s, GameData.activities.getValue("lesser_demon")))
    }

    @Test fun longRangeArcherTakesNoDamageFromMeleeAndBreaksSomeArrows() {
        val s0 = engine.setCombatStyle(at("qadu_march", "giant_rat"), CombatStyle.LONG).copy(
            equipped = GameData.starterGear + (EquipSlot.WEAPON to "scrapwood_shortbow"),
            inventory = mapOf("bronze_arrow" to 500L),
        )
        val s = engine.applyEnergy(s0, 200.0, 200.0, 0.0, NOW).state
        assertTrue(s.xpOf(Skill.RANGED) > 0.0)
        assertEquals(0.0, s.hpMissing, 1e-9)
        assertTrue(s.countOf("bronze_arrow") in 1L until 500L)
    }

    @Test fun bowWithoutArrowsCantFight() {
        val s = at("qadu_march", "giant_rat").copy(
            equipped = GameData.starterGear + (EquipSlot.WEAPON to "scrapwood_shortbow"),
        )
        assertEquals("Needs arrows", GameRules.blocker(s, GameData.activities.getValue("giant_rat")))
    }

    @Test fun demoniteArmorTradesDefenseForOffense() {
        val s = GameState(
            xp = Skill.entries.associateWith { XpTable.xpForLevel(90).toDouble() },
            equipped = GameData.starterGear + mapOf(
                EquipSlot.HEAD to "demonite_helmet", EquipSlot.BODY to "demonite_platebody",
                EquipSlot.LEGS to "demonite_platelegs", EquipSlot.SHIELD to "demonite_shield",
            ),
        )
        assertEquals(98.0, CombatMath.effectiveLevel(s, Skill.STRENGTH), 1e-9)
        assertEquals(98.0, CombatMath.effectiveLevel(s, Skill.ATTACK), 1e-9)
        assertEquals(78.0, CombatMath.effectiveLevel(s, Skill.DEFENSE), 1e-9)
    }
}

class EconomyTest {
    private val engine = GameEngine(Random(3))

    @Test fun everyMadeItemHasAValue() {
        GameData.activities.values.filter { it.kind == ActivityKind.PROCESS }.forEach { r ->
            r.outputs.forEach { assertTrue("${it.itemId} has no value", GameData.items.getValue(it.itemId).value > 0) }
        }
        // Made items are worth more than their inputs.
        assertTrue(GameData.items.getValue("bronze_bar").value > 2 * GameData.items.getValue("copper_ore").value - 1)
    }

    @Test fun lowLevelSmeltingSometimesFailsIntoScrap() {
        val s0 = GameState(locationId = "llano", queue = listOf(Job("smelt_bronze", 100)), lastOpenedEpochMs = NOW)
            .copy(inventory = mapOf("copper_ore" to 100L, "tin_ore" to 100L))
        val s = engine.applyEnergy(s0, 1_000.0, 1_000.0, 0.0, NOW).state
        val bars = s.countOf("bronze_bar")
        val scrap = s.countOf("bronze_scrap")
        assertEquals(100L, bars + scrap) // every attempt used its ore
        assertTrue(scrap > 0)
        assertTrue(bars > 30) // ~60 expected at a 40% fail rate
    }

    @Test fun failChanceDropsWithLevelAndStationQuality() {
        val smelt = GameData.activities.getValue("smelt_bronze")
        val novice = GameState(locationId = "llano")
        // Level 1, recipe 1, bronze tier 1, Ashford furnace quality 2: 45% - 5% = 40%.
        assertEquals(0.40, GameRules.failChance(novice, smelt), 1e-9)
        val better = novice.copy(locationId = "imperial_city_of_gabrycg") // furnace quality 8
        assertEquals(0.10, GameRules.failChance(better, smelt), 1e-9)
        val expert = novice.copy(xp = GameState.defaultXp() + (Skill.SMITHING to XpTable.xpForLevel(30).toDouble()))
        assertEquals(0.0, GameRules.failChance(expert, smelt), 1e-9)
    }

    @Test fun lowQualityStationCantAttemptHighTierRecipes() {
        val s = GameState(
            locationId = "llano",
            xp = GameState.defaultXp() + (Skill.SMITHING to XpTable.xpForLevel(40).toDouble()),
            inventory = mapOf("iron_ore" to 5L, "coal" to 5L),
        )
        assertEquals("Needs a better furnace", GameRules.blocker(s, GameData.activities.getValue("smelt_steel")))
        assertNull(GameRules.blocker(s, GameData.activities.getValue("smelt_iron")))
    }

    @Test fun failedSmithingGivesScrapThatResmelts() {
        assertEquals(listOf(Drop("bronze_scrap", 7)), GameData.activities.getValue("smith_bronze_platebody").failOutputs)
        assertEquals(listOf(Drop("iron_scrap", 4)), GameData.activities.getValue("smith_iron_platelegs").failOutputs)
        assertEquals(mapOf("bronze_scrap" to 2), GameData.activities.getValue("resmelt_bronze").inputs)
    }

    @Test fun buyAndSellAtShops() {
        val s0 = GameState(locationId = "llano", coins = 1_000L)
        val axe = GameData.items.getValue("bronze_axe")
        val bought = engine.buy(s0, ShopType.SMITHY, "bronze_axe", 2)
        assertEquals(2L, bought.countOf("bronze_axe"))
        assertEquals(1_000L - 2 * axe.value, bought.coins)

        val sold = engine.sell(bought, "bronze_axe")
        assertEquals(0L, sold.countOf("bronze_axe"))
        assertEquals(bought.coins + 2 * GameData.sellPrice(axe), sold.coins)

        // Ashford's smithy is tier 1: no steel.
        assertEquals(s0, engine.buy(s0, ShopType.SMITHY, "steel_axe", 1))
        // No shops in the wild.
        assertEquals(s0.copy(locationId = "qadu_march"), engine.buy(s0.copy(locationId = "qadu_march"), ShopType.SMITHY, "bronze_axe", 1))
    }

    @Test fun coinDropsGoToThePurse() {
        val s0 = GameState(locationId = "qadu_march", selectedActivityId = "goblin", lastOpenedEpochMs = NOW)
            .copy(inventory = mapOf("shrimp" to 50L))
        val s = engine.applyEnergy(s0, 1_000.0, 1_000.0, 0.0, NOW).state
        assertTrue(s.coins > 0)
        assertEquals(0L, s.countOf(GameData.COINS))
    }
}

class ConstructionTest {
    private val engine = GameEngine(Random(11))

    private fun withConstruction(level: Int) =
        GameState.defaultXp() + (Skill.CONSTRUCTION to XpTable.xpForLevel(level).toDouble())

    private val house = Structure("house")

    @Test fun everyBuildingMaterialExistsAndIsMakeable() {
        val made = GameData.activities.values.flatMap { it.outputs.map { o -> o.itemId } }.toSet()
        GameData.buildings.values.forEach { b ->
            b.materials.keys.forEach { id ->
                assertNotNull("${b.id} needs unknown $id", GameData.items[id])
                assertTrue("${b.id} needs $id, which nothing produces", id in made)
            }
        }
    }

    @Test fun buyLotThenBuildHouse() {
        val s0 = GameState(locationId = "llano", coins = 600L, lastOpenedEpochMs = NOW)
        val lot = engine.buyLot(s0)
        assertEquals(100L, lot.coins) // Ashford lots cost 500
        assertEquals("llano", lot.home?.townId)
        assertEquals("llano", GameRules.respawnLocation(GameState())) // no house yet: start town

        val ready = lot.copy(
            inventory = mapOf("scrapwood_plank" to 20L, "bronze_nails" to 15L, "clay" to 10L),
            queue = listOf(Job("build_house", 1)),
        )
        val r = engine.applyEnergy(ready, 1_000.0, 1_000.0, 0.0, NOW)
        val s = r.state
        assertTrue(s.home!!.hasHouse)
        assertTrue(s.queue.isEmpty())
        assertEquals(0L, s.countOf("scrapwood_plank"))
        assertTrue(r.events.any { it is GameEvent.BuildingComplete })
        assertEquals(300.0, s.xpOf(Skill.CONSTRUCTION), 1e-6)
    }

    @Test fun buildingWorkCarriesOverBetweenSyncs() {
        val s0 = GameState(
            locationId = "llano", home = Home("llano"), selectedActivityId = "build_house", lastOpenedEpochMs = NOW,
            inventory = mapOf("scrapwood_plank" to 20L, "bronze_nails" to 15L, "clay" to 10L),
        )
        val half = engine.applyEnergy(s0, 60.0, 60.0, 0.0, NOW).state // ≈145 of 300 work
        assertEquals(1, half.projects.size)
        assertEquals(0L, half.countOf("clay")) // materials taken up front
        val done = engine.applyEnergy(half, 100.0, 100.0, 0.0, NOW).state
        assertTrue(done.home!!.hasHouse)
        assertTrue(done.projects.isEmpty())
    }

    @Test fun localFacilityAddsAStationOutsideTown() {
        val s0 = GameState(
            locationId = "qadu_march", xp = withConstruction(5), selectedActivityId = "build_anvil_1",
            inventory = mapOf("cedar_plank" to 10L, "bronze_nails" to 15L, "clay" to 10L), lastOpenedEpochMs = NOW,
        )
        assertNull(GameRules.stationsHere(s0)[Station.ANVIL])
        val s = engine.applyEnergy(s0, 500.0, 500.0, 0.0, NOW).state
        assertEquals(2, GameRules.stationsHere(s)[Station.ANVIL])
        assertNull(GameRules.blocker(s.copy(inventory = mapOf("bronze_bar" to 1L)), GameData.activities.getValue("smith_bronze_sword")))
    }

    @Test fun locationsHaveLimitedSpace() {
        val s = GameState(
            locationId = "qadu_march", xp = withConstruction(5),
            facilities = mapOf("qadu_march" to listOf(Structure("anvil_1"), Structure("furnace_1"))),
            inventory = mapOf("cedar_plank" to 10L, "bronze_nails" to 15L, "clay" to 10L),
        )
        assertEquals("Not enough space", GameRules.blocker(s, GameData.activities.getValue("build_range_1")))
    }

    @Test fun replacingAFacilityTearsDownTheOldOneForPartialMaterials() {
        val s0 = GameState(
            locationId = "qadu_march", xp = withConstruction(30), selectedActivityId = "build_anvil_2",
            facilities = mapOf("qadu_march" to listOf(Structure("anvil_1"))),
            inventory = mapOf("teak_plank" to 10L, "steel_nails" to 15L, "stone_block" to 10L), lastOpenedEpochMs = NOW,
        )
        val s = engine.applyEnergy(s0, 1_000.0, 1_000.0, 0.0, NOW).state
        assertEquals(listOf("anvil_2"), s.facilities.getValue("qadu_march").map { it.buildingId })
        assertEquals(4, GameRules.stationsHere(s)[Station.ANVIL])
        // 20% + 0.5% × 30 = 35% of 10 planks / 15 nails / 10 clay, rounded down.
        assertEquals(3L, s.countOf("cedar_plank"))
        assertEquals(5L, s.countOf("bronze_nails"))
        assertEquals(3L, s.countOf("clay"))
    }

    @Test fun storageWingAddsSlotsEverywhere() {
        val s = GameState(locationId = "mountains_of_madness", home = Home("llano", listOf(house, Structure("storage_2"))))
        assertEquals(16 + 8, GameRules.inventorySlots(s))
    }

    @Test fun structuresWearWithEffortAndCanBeRepaired() {
        val s0 = GameState(locationId = "llano", home = Home("llano", listOf(house)), lastOpenedEpochMs = NOW)
        val worn = engine.applyEnergy(s0, 2_000.0, 2_000.0, 0.0, NOW).state
        assertEquals(0.9, worn.home!!.structures.single().condition, 1e-9) // 2,000 effort = 10%
        assertNull(GameRules.blocker(
            worn.copy(inventory = mapOf("scrapwood_plank" to 5L, "bronze_nails" to 4L, "clay" to 3L)),
            GameData.activities.getValue("repair_house"),
        ))
    }

    @Test fun movingHomeIsALockedTripThatRebuildsOnArrival() {
        val s0 = GameState(locationId = "llano", coins = 2_000L, home = Home("llano", listOf(house)))
        val fee = GameRules.lotPrice("waltin_stronghold")
        var s = engine.startMove(s0, "waltin_stronghold")
        assertEquals(2_000L - fee, s.coins)
        assertEquals("waltin_stronghold", s.travel?.toId)
        assertEquals(s, engine.startTravel(s, "imperial_city_of_gabrycg")) // locked

        val r = engine.applyEnergy(s, 100.0, 100.0, 2_000.0, NOW)
        s = r.state
        assertNull(s.move)
        assertEquals("waltin_stronghold", s.home?.townId)
        assertTrue(s.home!!.hasHouse)
        assertTrue(r.events.any { it is GameEvent.HomeMoved })
        assertEquals("waltin_stronghold", GameRules.respawnLocation(s))
    }

    @Test fun cancellingAMoveRefundsTheFee() {
        val s0 = GameState(locationId = "llano", coins = 2_000L, home = Home("llano", listOf(house)))
        val cancelled = engine.cancelMove(engine.startMove(s0, "waltin_stronghold"))
        assertEquals(2_000L, cancelled.coins)
        assertNull(cancelled.move)
        assertEquals("llano", cancelled.home?.townId)
        assertTrue(cancelled.isTravelling) // still has to finish the trip somewhere
    }

    @Test fun cantMoveToALotThatsTooSmall() {
        val wings = listOf("storage_1", "kitchen_1", "bedroom_1", "study_1").map { Structure(it) }
        val s = GameState(locationId = "llano", coins = 5_000L, home = Home("llano", listOf(house) + wings))
        assertEquals("Lot too small: tear down 2 units first", GameRules.moveBlocker(s, "waltin_stronghold"))
    }

    @Test fun defeatRespawnsAtHome() {
        val s0 = GameState(
            locationId = "mountains_of_madness", selectedActivityId = "lesser_demon", defeatOption = DefeatOption.RESPAWN,
            home = Home("waltin_stronghold", listOf(house)), lastOpenedEpochMs = NOW,
        )
        val s = engine.applyEnergy(s0, 300.0, 300.0, 0.0, NOW).state
        assertEquals("waltin_stronghold", s.locationId)
    }
}

class QuestTest {
    private val engine = GameEngine(Random(5))

    private fun questAt(id: String, location: String, counters: Map<String, Long> = emptyMap()) =
        GameState(locationId = location, quest = QuestState(id, counters = counters), lastOpenedEpochMs = NOW)

    @Test fun everyQuestReferenceResolves() {
        Quests.all.values.forEach { q ->
            q.next?.let { assertNotNull("${q.id} -> unknown next $it", Quests.all[it]) }
            q.reward.items.keys.forEach { assertNotNull("${q.id} rewards unknown $it", GameData.items[it]) }
            q.steps.forEach { step ->
                when (val c = step.condition) {
                    is QuestCondition.AtLocation -> assertNotNull(GameData.locations[c.locationId])
                    is QuestCondition.Gain -> c.items.keys.forEach { assertNotNull("${q.id} needs unknown $it", GameData.items[it]) }
                    is QuestCondition.Defeat -> assertNotNull(GameData.enemies[c.enemyId])
                    else -> Unit
                }
            }
        }
        assertEquals(Quests.FIRST, GameState().quest?.questId)
    }

    @Test fun linkingHealthCompletesTheFirstQuestAndStartsTheNext() {
        val s0 = GameState(healthLinked = true)
        val r = engine.progressQuests(s0, emptyList(), NOW)
        assertTrue(r.events.any { it is GameEvent.QuestComplete })
        assertEquals("off_the_beaten_path", r.state.quest?.questId)
        assertEquals(10L, r.state.countOf("bluegill"))
        assertEquals(25L, r.state.coins)
    }

    @Test fun arrivingCompletesTheTravelQuest() {
        val s = engine.progressQuests(questAt("off_the_beaten_path", "qadu_march"), emptyList(), NOW).state
        assertEquals("rock_solid", s.quest?.questId)
        assertEquals(50.0, s.xpOf(Skill.AGILITY), 1e-9)
    }

    @Test fun gatheringCountsTowardGainSteps() {
        var s = questAt("rock_solid", "qadu_march").copy(selectedActivityId = "copper_rock")
        s = engine.applyEnergy(s, 100.0, 100.0, 0.0, NOW).state // ≈13 copper
        assertEquals("rock_solid", s.quest?.questId)
        assertTrue(s.quest!!.counters.getValue("copper_ore") >= 10)

        s = engine.applyEnergy(s.copy(selectedActivityId = "tin_rock"), 100.0, 100.0, 0.0, NOW).state
        assertEquals("fire_it_up", s.quest?.questId)
        assertEquals(10L, s.countOf("raw_bluegill"))
    }

    @Test fun rewardsDontCountTowardTheNextQuest() {
        // Finishing Rock Solid hands out raw bluegill; Fire It Up's first step wants logs and its second
        // wants cooked bluegill, so nothing should carry over.
        val s0 = questAt("rock_solid", "qadu_march", mapOf("copper_ore" to 10L, "tin_ore" to 9L))
        val r = engine.progressQuests(s0, listOf(GameEvent.ItemsGained("tin_ore", 1, ItemDestination.INVENTORY)), NOW)
        assertEquals(QuestState("fire_it_up"), r.state.quest)
    }

    @Test fun killsCountTowardDefeatSteps() {
        val s0 = questAt("pest_control", "qadu_march").copy(
            selectedActivityId = "giant_rat", inventory = mapOf("shrimp" to 50L),
        )
        val s = engine.applyEnergy(s0, 300.0, 300.0, 0.0, NOW).state
        assertEquals("safe_keeping", s.quest?.questId)
        assertEquals(1L, s.countOf("scrapwood_shortbow"))
        assertEquals(50L, s.countOf("bronze_arrow"))
    }

    @Test fun depositingFinishesSafeKeeping() {
        var s = engine.progressQuests(questAt("safe_keeping", "llano").copy(inventory = mapOf("bones" to 3L)), emptyList(), NOW).state
        assertEquals(1, s.quest?.stepIndex) // already in Ashford
        s = engine.progressQuests(engine.deposit(s, "bones"), emptyList(), NOW).state
        assertEquals("plan_ahead", s.quest?.questId)
        assertEquals(100L, s.coins)
    }

    @Test fun smithingBronzeToolsEndsTheTutorial() {
        val s0 = questAt("hot_metal", "llano")
        val gained = listOf(
            GameEvent.ItemsGained("bronze_pickaxe", 1, ItemDestination.INVENTORY),
            GameEvent.ItemsGained("bronze_axe", 1, ItemDestination.INVENTORY),
        )
        val s = engine.progressQuests(s0, gained, NOW).state
        assertNull(s.quest)
        assertTrue("hot_metal" in s.completedQuests)
        assertEquals(200L, s.coins)
    }
}

class DevOptionsTest {
    private val engine = GameEngine(Random(1))

    @Test fun travelScaleShrinksTrips() {
        val full = GameRules.distanceTo(GameState(), "qadu_march")
        val s = engine.setDevTravelScale(GameState(), 0.1)
        assertEquals(full * 0.1, GameRules.distanceTo(s, "qadu_march"), 1e-6)
        assertEquals(full * 0.1, engine.startTravel(s, "qadu_march").travel!!.totalMeters, 1e-6)
    }

    @Test fun changingScaleMidTripKeepsTheSameFractionDone() {
        var s = engine.startTravel(GameState(), "qadu_march")
        s = engine.applyEnergy(s, 0.0, 0.0, 390.0, NOW).state // about halfway
        val fraction = s.travel!!.fraction
        s = engine.setDevTravelScale(s, 0.01)
        assertEquals(fraction, s.travel!!.fraction, 1e-6f)
    }
}

class AlchemyTest {
    private val engine = GameEngine(Random(9))

    private fun withLevel(skill: Skill, level: Int) =
        GameState.defaultXp() + (skill to XpTable.xpForLevel(level).toDouble())

    @Test fun everyPotionIsBrewableFromForagedOrDroppedIngredients() {
        val gathered = GameData.activities.values.filter { it.kind == ActivityKind.GATHER }.flatMap { a -> a.outputs.map { it.itemId } }
        val dropped = GameData.enemies.values.flatMap { e -> e.drops.map { it.itemId } }
        val placed = GameData.locations.values.flatMap { it.activityIds }.toSet()
        GameData.potions.keys.forEach { id ->
            val recipe = GameData.activities.getValue("brew_$id")
            assertEquals(Skill.ALCHEMY, recipe.skill)
            // Every non-vial ingredient comes from foraging, monster drops or other gathering.
            (recipe.inputs.keys - "vial").forEach { input ->
                assertTrue("$id needs $input, which nothing gathers or drops", input in gathered || input in dropped)
            }
        }
        GameData.activities.values.filter { it.id.endsWith("_patch") }.forEach {
            assertTrue("${it.id} isn't placed anywhere", it.id in placed)
        }
    }

    @Test fun toughAndStuddedLeatherAreNowCraftable() {
        val made = GameData.activities.values.flatMap { a -> a.outputs.map { it.itemId } }.toSet()
        assertTrue(Hide.TOUGH_LEATHER.itemId in made)
        assertTrue(Hide.STUDDED_LEATHER.itemId in made)
    }

    @Test fun brewAtTheAshfordLab() {
        val s0 = GameState(
            locationId = "llano", xp = withLevel(Skill.ALCHEMY, 30), lastOpenedEpochMs = NOW,
            inventory = mapOf("bramblecap" to 5L, "vial" to 5L), queue = listOf(Job("brew_foragers_draught", 5)),
        )
        val s = engine.applyEnergy(s0, 500.0, 500.0, 0.0, NOW).state
        assertEquals(5L, s.countOf("foragers_draught"))
        assertEquals(0L, s.countOf("vial"))
    }

    @Test fun sameGroupRefreshesDifferentGroupsStack() {
        var s = GameState(inventory = mapOf("foragers_draught" to 2L, "attack_potion" to 1L))
        s = engine.drink(s, "foragers_draught")
        s = s.copy(buffs = s.buffs.map { it.copy(effortLeft = 50.0) }) // mostly used up
        s = engine.drink(s, "foragers_draught")
        assertEquals(listOf(Buff("foragers_draught", 300.0)), s.buffs) // refreshed, not stacked
        s = engine.drink(s, "attack_potion")
        assertEquals(2, s.buffs.size)
        assertEquals(4.0, CombatMath.effectiveLevel(s, Skill.ATTACK), 1e-9) // level 1 + 3
    }

    @Test fun gatheringXpBoostAndWearingOff() {
        val base = GameState(locationId = "qadu_march", selectedActivityId = "copper_rock", lastOpenedEpochMs = NOW)
        val plain = engine.applyEnergy(base, 300.0, 300.0, 0.0, NOW).state
        val r = engine.applyEnergy(base.copy(buffs = listOf(Buff("foragers_draught", 300.0))), 300.0, 300.0, 0.0, NOW)
        assertEquals(plain.xpOf(Skill.MINING) * 1.1, r.state.xpOf(Skill.MINING), 1e-6)
        assertTrue(r.state.buffs.isEmpty()) // 300 effort used up
        assertTrue(r.events.any { it is GameEvent.BuffExpired })
    }

    @Test fun strideTonicStretchesDistance() {
        val s0 = engine.startTravel(GameState(buffs = listOf(Buff("stride_tonic", 400.0))), "qadu_march")
        val s = engine.applyEnergy(s0, 0.0, 0.0, 100.0, NOW).state
        assertEquals(120.0, s.travel!!.progressMeters, 1e-9)
    }
}

class QualityOfLifeTest {
    private val engine = GameEngine(Random(21))

    @Test fun devFinishGathersExactlyOne() {
        val s0 = GameState(locationId = "qadu_march", selectedActivityId = "copper_rock", lastOpenedEpochMs = NOW)
        val s = engine.devFinishCurrent(s0, NOW).state
        assertEquals(1L, s.countOf("copper_ore"))
        val result = s.recentResults.single()
        assertTrue(result.ok)
        assertEquals(1L, result.items["copper_ore"]) // plus, rarely, an amethyst
        assertEquals(17.5, s.xpOf(Skill.MINING), 1e-3)
    }

    @Test fun devFinishMakesOneAttemptIncludingFailure() {
        var s = GameState(
            locationId = "llano", lastOpenedEpochMs = NOW,
            inventory = mapOf("copper_ore" to 20L, "tin_ore" to 20L), queue = listOf(Job("smelt_bronze", 20)),
        )
        repeat(20) { s = engine.devFinishCurrent(s, NOW).state }
        val bars = s.countOf("bronze_bar")
        val scrap = s.countOf("bronze_scrap")
        assertEquals(20L, bars + scrap) // one attempt per press
        assertEquals(20, s.recentResults.size)
        assertEquals(scrap.toInt(), s.recentResults.count { !it.ok }) // failures logged as failures (40% here)
    }

    @Test fun devFinishKillsOneEnemyAndArrivesOnTrips() {
        val fight = GameState(locationId = "qadu_march", selectedActivityId = "giant_rat", lastOpenedEpochMs = NOW)
        val after = engine.devFinishCurrent(fight, NOW).state
        assertEquals(1L, after.countOf("bones"))
        assertEquals("giant_rat", after.recentResults.single().activityId)

        val trip = engine.startTravel(GameState(), "waltin_stronghold")
        val r = engine.devFinishCurrent(trip, NOW)
        assertEquals("waltin_stronghold", r.state.locationId)
        assertTrue(r.events.any { it is GameEvent.Arrived })
    }

    @Test fun devFinishCompletesABuild() {
        val s0 = GameState(
            locationId = "llano", home = Home("llano"), selectedActivityId = "build_house", lastOpenedEpochMs = NOW,
            inventory = mapOf("scrapwood_plank" to 20L, "bronze_nails" to 15L, "clay" to 10L),
        )
        assertTrue(engine.devFinishCurrent(s0, NOW).state.home!!.hasHouse)
    }

    @Test fun resultsLogKeepsTheLast25() {
        val s0 = GameState(locationId = "qadu_march", selectedActivityId = "copper_rock", lastOpenedEpochMs = NOW)
        val s = engine.applyEnergy(s0, 1_000.0, 1_000.0, 0.0, NOW).state // 137 ores
        assertEquals(Balance.RESULT_LOG_SIZE, s.recentResults.size)
        assertTrue(s.recentResults.all { it.ok && it.activityId == "copper_rock" })
    }

    @Test fun jobTargetsAdjustButNeverBelowDone() {
        val s0 = GameState(queue = listOf(Job("copper_rock", target = 5, done = 3)))
        assertEquals(9L, engine.setJobTarget(s0, 0, 9).queue[0].target)
        assertEquals(4L, engine.setJobTarget(s0, 0, 1).queue[0].target)
        assertNull(engine.setJobTarget(s0, 0, null).queue[0].target)
    }

    @Test fun progressShowsHowFarIntoTheNextAction() {
        val s = GameState(
            locationId = "qadu_march", selectedActivityId = "copper_rock",
            actionCarry = mapOf("copper_rock" to 0.4),
        )
        val p = GameRules.currentProgress(s)!!
        assertEquals(0.4f, p.fraction, 1e-6f)
        assertEquals("Next Copper ore: 40%", p.label)
    }
}

class GemAndDropTest {
    private val engine = GameEngine(Random(33))

    @Test fun eachMetalDepositHasItsGemstone() {
        val expected = mapOf(
            "copper_rock" to "amethyst", "tin_rock" to "amethyst", "iron_rock" to "ruby", "orichalcum_rock" to "topaz",
            "mithral_rock" to "sapphire", "adamantine_rock" to "emerald", "draconium_rock" to "diamond",
            "demonite_rock" to "black_diamond", "aetherite_rock" to "brilliant_diamond",
        )
        expected.forEach { (rock, gem) ->
            val drop = GameData.activities.getValue(rock).outputs.single { it.itemId == gem }
            assertEquals(Balance.GEM_CHANCE, drop.chance, 1e-12)
            assertEquals(ItemCategory.GEM, GameData.items.getValue(gem).category)
        }
        assertTrue(GameData.activities.getValue("coal_rock").outputs.none { GameData.items[it.itemId]?.category == ItemCategory.GEM })
    }

    @Test fun miningSometimesFindsGems() {
        val s0 = GameState(locationId = "qadu_march", selectedActivityId = "copper_rock", lastOpenedEpochMs = NOW)
        val s = engine.applyEnergy(s0, 10_000.0, 10_000.0, 0.0, NOW).state // a long session: ~1,000+ ores
        assertTrue(s.countOf("amethyst") in 1L until s.countOf("copper_ore") / 10)
    }

    @Test fun droppingPutsTheStackOnTheGroundHere() {
        val s0 = GameState(locationId = "qadu_march", inventory = mapOf("bones" to 7L, "copper_ore" to 2L))
        val s = engine.dropItem(s0, "bones", null, NOW)
        assertEquals(0L, s.countOf("bones"))
        assertEquals(GroundStack("qadu_march", "bones", 7L, NOW + Balance.GROUND_ITEM_LIFETIME_MS), s.ground.single())
        assertEquals(1, s.inventory.size) // slot freed
        assertEquals(7L, engine.pickUpGround(s, NOW).countOf("bones")) // and it can be picked back up
        assertEquals(s0.copy(travel = Travel("llano", "qadu_march", 100.0)).inventory,
            engine.dropItem(s0.copy(travel = Travel("llano", "qadu_march", 100.0)), "bones", null, NOW).inventory) // not while travelling
    }
}

class HilondeTest {
    private val engine = GameEngine(Random(2))

    @Test fun worldGraphIsLoaded() {
        assertEquals(69, GameData.locations.size)
        assertEquals(222, GameData.routes.size)
        assertEquals("llano", GameState().locationId)
        // Llano → Twilight Vale is 7R 2P 3F = 7 + 2.5 + 4.5 = 14 road-hexes = 1.4 km.
        val r = GameData.route("llano", "twilight_vale")!!
        assertEquals(14.0, r.cost, 1e-9)
        assertEquals(1_400.0, r.meters, 1e-9)
        assertEquals(r, GameData.route("twilight_vale", "llano")) // same both ways
    }

    @Test fun agilityLimitsRouteLength() {
        val novice = GameState()
        val options = GameRules.travelOptions(novice).associateBy { it.locationId }
        assertEquals(6, options.size) // Llano's routes only
        assertNull(options.getValue("qadu_march").blocker) // 10.5
        assertNull(options.getValue("waltin_stronghold").blocker) // 12
        assertEquals("Needs Agility 8", options.getValue("twilight_vale").blocker) // 14
        assertEquals(novice, engine.startTravel(novice, "twilight_vale")) // can't go yet
        assertEquals(novice, engine.startTravel(novice, "pridda_vale")) // not connected to Llano
        assertEquals(107.0, Balance.maxRouteCost(90), 1e-9)
        assertEquals(107.0, Balance.maxRouteCost(99), 1e-9)

        val agile = novice.copy(xp = GameState.defaultXp() + (Skill.AGILITY to XpTable.xpForLevel(8).toDouble()))
        assertNotNull(engine.startTravel(agile, "twilight_vale").travel)
    }

    @Test fun midTripRedirectCountsDistanceAlreadyWalked() {
        var s = engine.startTravel(GameState(), "waltin_stronghold") // 1,200 m
        s = engine.applyEnergy(s, 0.0, 0.0, 600.0, NOW).state
        s = engine.startTravel(s, "qadu_march") // 1,050 m route from Llano; 600 already walked
        assertEquals("qadu_march", s.travel!!.toId)
        assertEquals(450.0, s.travel!!.remainingMeters, 1e-9)

        var far = engine.startTravel(GameState(), "waltin_stronghold")
        far = engine.applyEnergy(far, 0.0, 0.0, 1_100.0, NOW).state
        far = engine.startTravel(far, "qadu_march") // 1,100 walked >= 1,050: arrive at once
        assertNull(far.travel)
        assertEquals("qadu_march", far.locationId)
    }

    @Test fun arrivingDiscoversAndRevealsNeighbors() {
        assertEquals(setOf("llano"), GameState().discovered)
        assertTrue("qadu_march" in GameRules.knownLocations(GameState()))
        assertTrue("pridda_vale" !in GameRules.knownLocations(GameState()))

        val s = engine.devFinishCurrent(engine.startTravel(GameState(), "waltin_stronghold"), NOW).state
        assertTrue("waltin_stronghold" in s.discovered)
        assertTrue("pridda_vale" in GameRules.knownLocations(s)) // a Waltin neighbor
    }

    @Test fun atlasSearchesOnlyWhatYouveSeen() {
        val start = GameState()
        assertTrue(GameRules.atlas(start, "copper").isEmpty()) // Qadu March has copper but is unexplored
        val visited = start.copy(discovered = setOf("llano", "qadu_march"))
        val hit = GameRules.atlas(visited, "copper").single()
        assertEquals("qadu_march", hit.locationId)
        assertEquals(listOf("llano", "qadu_march"), hit.path)
        assertEquals(1_050.0, hit.meters!!, 1e-9)
        assertTrue(GameRules.atlas(visited, "bank").any { it.locationId == "llano" })
    }
}

class FishingTest {
    private val engine = GameEngine(Random(7))
    private val now = 1_700_000_000_000L

    private fun fishing(spot: String, level: Int) = GameState(
        locationId = "llano",
        xp = GameState.defaultXp() + (Skill.FISHING to XpTable.xpForLevel(level).toDouble()),
        selectedActivityId = spot,
        lastOpenedEpochMs = now,
    )

    @Test fun everyWaterHasItsFishAndEveryFishCanBeCooked() {
        for (water in Water.entries) {
            val spots = GameData.activities.values.filter { it.id.startsWith(water.name.lowercase() + "_") }
            assertTrue("$water has spots", spots.size >= 8)
            assertEquals(1, spots.minOf { it.levelReq })
            for (spot in spots) {
                val raw = spot.outputs.single().itemId
                assertNotNull("cook ${spot.id}", GameData.activities.values.firstOrNull { it.kind == ActivityKind.PROCESS && raw in it.inputs })
                assertEquals(listOf(Drop(GameData.CARP)), spot.failOutputs)
            }
        }
        // Same fish in two waters: two spots, one item.
        assertEquals("raw_perch", GameData.activities.getValue("pond_perch").outputs.single().itemId)
        assertEquals("raw_perch", GameData.activities.getValue("lake_perch").outputs.single().itemId)
    }

    @Test fun carpCantBeCookedAndSellsForOneCoin() {
        assertNull(GameData.activities.values.firstOrNull { GameData.CARP in it.inputs })
        assertEquals(1, GameData.items.getValue(GameData.CARP).value)
    }

    @Test fun lowLevelsCatchCarpAndHighLevelsStillSometimesDo() {
        val atReq = GameRules.failChance(fishing("pond_bluegill", 1), GameData.activities.getValue("pond_bluegill"))
        val wayOver = GameRules.failChance(fishing("pond_bluegill", 90), GameData.activities.getValue("pond_bluegill"))
        assertEquals(Balance.GATHER_FAIL_BASE_CHANCE, atReq, 1e-9)
        assertEquals(Balance.GATHER_FAIL_MIN_CHANCE, wayOver, 1e-9)

        val s = engine.applyEnergy(fishing("pond_bluegill", 1), 500.0, 500.0, 0.0, now).state
        val carp = s.countOf(GameData.CARP) + (s.bank[GameData.CARP] ?: 0L)
        val fish = s.countOf("raw_bluegill") + (s.bank["raw_bluegill"] ?: 0L)
        assertTrue("caught carp", carp > 0)
        assertTrue("caught bluegill", fish > carp)
    }
}

class PlanAheadTest {
    private val engine = GameEngine(Random(3))
    private val now = 1_700_000_000_000L

    /** At Llano, on the way to Qadu March (1,050 m), having been there before or not. */
    private fun onTheWay(visited: Boolean): GameState {
        val start = GameState(
            lastOpenedEpochMs = now,
            discovered = if (visited) setOf("llano", "qadu_march") else setOf("llano"),
        )
        return engine.startTravel(start, "qadu_march").also { assertNotNull(it.travel) }
    }

    @Test fun onlyVisitedDestinationsCanBePlannedFor() {
        val ahead = GameRules.planAheadState(onTheWay(visited = true))!!
        assertEquals("qadu_march", ahead.locationId)
        assertNull(ahead.travel)
        assertTrue("copper_rock" in GameRules.visibleActivities(ahead).map { it.id })
        assertNull(GameRules.planAheadState(onTheWay(visited = false)))
        assertNull(GameRules.planAheadState(GameState()))
    }

    @Test fun selectingOnTheWayPicksWhatToDoOnArrival() {
        val s = engine.selectActivity(onTheWay(visited = true), "copper_rock")
        assertEquals("copper_rock", s.selectedActivityId)
        // Not at the destination: refused.
        assertNull(engine.selectActivity(onTheWay(visited = true), "pond_bluegill").selectedActivityId)
        // Unknown destination: refused.
        assertNull(engine.selectActivity(onTheWay(visited = false), "copper_rock").selectedActivityId)

        // Walk the whole way plus spare calories: the selection survives arrival and gets them.
        val arrived = engine.applyEnergy(s, 400.0, 400.0, 1_100.0, now).state
        assertEquals("qadu_march", arrived.locationId)
        assertEquals("copper_rock", arrived.selectedActivityId)
        assertTrue(arrived.countOf("copper_ore") > 0)
    }

    @Test fun jobsQueuedOnTheWayRunOnArrival() {
        val s0 = engine.enqueue(onTheWay(visited = true), "tin_rock", 5)
        val walking = engine.applyEnergy(s0, 50.0, 50.0, 500.0, now).state
        assertTrue(walking.isTravelling)
        assertEquals(0L, walking.countOf("tin_ore"))

        val arrived = engine.applyEnergy(walking, 1_000.0, 1_000.0, 600.0, now).state
        assertFalse(arrived.isTravelling)
        assertEquals(5L, arrived.countOf("tin_ore"))
        assertTrue(arrived.queue.isEmpty())
    }

    @Test fun aSelectionThatCantRunOnArrivalFallsBackToAuto() {
        // Picked at Llano before leaving, then a trip to a place without it.
        val trip = engine.startTravel(GameState(lastOpenedEpochMs = now), "qadu_march")
            .copy(selectedActivityId = "pond_bluegill")
        val arrived = engine.applyEnergy(trip, 0.0, 0.0, 1_100.0, now).state
        assertEquals("qadu_march", arrived.locationId)
        assertNull(arrived.selectedActivityId)
    }
}
