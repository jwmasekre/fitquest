package com.fitquest.game

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

// ------------------------------------------------------------------------------------------ types

@Serializable
enum class EquipSlot(val displayName: String, val isArmor: Boolean = false) {
    PICKAXE("pickaxe"),
    AXE("axe"),
    WEAPON("weapon"),
    SHIELD("shield", isArmor = true),
    HEAD("head", isArmor = true),
    BODY("body", isArmor = true),
    LEGS("legs", isArmor = true),
}

enum class Station(val displayName: String) {
    FURNACE("furnace"),
    ANVIL("anvil"),
    RANGE("range"),
    WORKBENCH("workbench"),
    TANNERY("tannery"),
    SAWMILL("sawmill"),
    ALCHEMY_LAB("alchemy lab"),
    ENCHANTING_ALTAR("enchanting altar"),
}

enum class ItemCategory {
    CURRENCY, ORE, LOG, BAR, SCRAP, COMPONENT, HIDE, RAW_FOOD, FOOD,
    METAL_GEAR, WOOD_GEAR, LEATHER_GEAR, AMMO, JUNK, POTION, GEM,
}

/**
 * What drinking a potion does, for [durationEffort] effort (active kcal + resting kcal / 10).
 * Potions in the same [group] replace each other (refresh); different groups stack.
 */
data class PotionEffect(
    val itemId: String,
    val group: String,
    val durationEffort: Double,
    /** Extra XP, as a fraction, for every skill in a category (0.1 = +10%). */
    val xpBoost: Map<SkillCategory, Double> = emptyMap(),
    /** Boosts to effective combat levels, like armor bonuses. */
    val levelBoost: Map<Skill, Double> = emptyMap(),
    /** Multiplies distance from real-world movement. */
    val travelMultiplier: Double = 1.0,
) {
    val summary: String
        get() = buildList {
            xpBoost.forEach { (cat, f) -> add("+${(f * 100).toInt()}% ${cat.displayName.lowercase()} XP") }
            levelBoost.forEach { (skill, b) -> add("${if (b >= 0) "+" else ""}${b.toInt()} ${skill.displayName}") }
            if (travelMultiplier != 1.0) add("+${((travelMultiplier - 1) * 100).toInt()}% travel distance")
        }.joinToString() + " for ${durationEffort.toInt()} effort"
}

@Serializable
enum class ShopType(val displayName: String) {
    GENERAL("General store"),
    SMITHY("Smithy"),
    BAKERY("Bakery"),
    BAR("Bar");

    fun sells(item: Item): Boolean = when (this) {
        GENERAL -> item.category in setOf(ItemCategory.WOOD_GEAR, ItemCategory.AMMO, ItemCategory.COMPONENT, ItemCategory.LOG)
        SMITHY -> item.category in setOf(ItemCategory.BAR, ItemCategory.METAL_GEAR)
        BAKERY, BAR -> item.category == ItemCategory.FOOD
    }

    fun buys(item: Item): Boolean = item.value > 0 && when (this) {
        GENERAL -> item.category != ItemCategory.CURRENCY
        SMITHY -> item.category in setOf(ItemCategory.ORE, ItemCategory.BAR, ItemCategory.SCRAP, ItemCategory.METAL_GEAR)
        BAKERY -> item.category in setOf(ItemCategory.FOOD, ItemCategory.RAW_FOOD)
        BAR -> item.category == ItemCategory.FOOD
    }
}

data class Item(
    val id: String,
    val name: String,
    val category: ItemCategory,
    /** Quality tier, for shop stock. */
    val tier: Int = 0,
    /** Shop price in coins. Raw items are set by hand; made items are derived from their recipe. */
    val value: Int = 0,
    val healAmount: Int = 0,
)

data class Equipment(
    val itemId: String,
    val slot: EquipSlot,
    val tier: Int,
    /** Gathering tools and weapons: XP-rate and yield multiplier. */
    val multiplier: Double,
    val perk: ToolPerk,
    val equipSkill: Skill,
    val equipLevel: Int,
    val ranged: Boolean = false,
    // ---- combat stats
    val accuracy: Int = 0,
    val power: Int = 0,
    val armor: Int = 0,
    val evasion: Int = 0,
    /** Seconds between attacks (weapons). */
    val interval: Double = 2.4,
    /** Boosts (or penalties) to effective levels used in combat formulas. */
    val levelBonus: Map<Skill, Double> = emptyMap(),
)

data class Ammo(val itemId: String, val tier: Int, val power: Int, val baseBreakChance: Double)

data class Enemy(
    val id: String,
    val name: String,
    val combatLevel: Int,
    val hp: Int,
    val attack: Int,
    /** Evasion. */
    val agility: Int,
    val armor: Int,
    val maxHit: Int,
    val interval: Double,
    /** Ranged attackers can still hit a long-range archer. */
    val rangedAttacker: Boolean = false,
    val drops: List<Drop> = emptyList(),
)

enum class ActivityKind { GATHER, COMBAT, PROCESS, BUILD }

// ---- construction

enum class BuildingKind { HOUSE, WING, FACILITY }

enum class WingType(val displayName: String) {
    STORAGE("Storage wing"),
    WORKSHOP("Workshop"),
    KITCHEN("Kitchen"),
    BEDROOM("Bedroom"),
    STUDY("Study"),
    ALTAR("Altar room"),
}

/**
 * Something Construction can build. Houses and wings go in the player's home; facilities go
 * outside towns. One building per [group] per place: building another in the same group
 * (a better furnace, the next storage tier) replaces the old one.
 */
data class BuildingDef(
    val id: String,
    val name: String,
    val kind: BuildingKind,
    val tier: Int,
    val levelReq: Int,
    val materials: Map<String, Int>,
    /** Work needed, in Construction XP. */
    val workXp: Double,
    /** Space used, in build units, before the Construction-level footprint discount. */
    val size: Int,
    val wing: WingType? = null,
    /** Stations provided, with their quality. */
    val stations: Map<Station, Int> = emptyMap(),
    val extraSlots: Int = 0,
    /** HP regen multiplier while at home (bedroom). */
    val regenMultiplier: Double = 1.0,
) {
    val group: String
        get() = when (kind) {
            BuildingKind.HOUSE -> "house"
            BuildingKind.WING -> "wing_${wing?.name}"
            BuildingKind.FACILITY -> "facility_${stations.keys.firstOrNull()?.name}"
        }
}

/** One output roll per action. chance < 1 makes it a random drop. */
data class Drop(val itemId: String, val quantity: Int = 1, val chance: Double = 1.0)

data class Activity(
    val id: String,
    val name: String,
    val kind: ActivityKind,
    /** null for COMBAT: the current combat style decides the skill. */
    val skill: Skill?,
    val levelReq: Int,
    val xpPerAction: Double,
    val toolSlot: EquipSlot? = null,
    val minToolTier: Int = 0,
    val inputs: Map<String, Int> = emptyMap(),
    val outputs: List<Drop> = emptyList(),
    /** PROCESS only. null = can be done anywhere by hand. */
    val station: Station? = null,
    /** PROCESS only. Can fall back to a campfire (burning logs) where the station is missing. */
    val campfireOk: Boolean = false,
    /** PROCESS only. Recipe tier: the station must be at least this quality. */
    val tier: Int = 0,
    /** PROCESS only. What a failed attempt produces instead of [outputs] (inputs are still used). */
    val failOutputs: List<Drop> = emptyList(),
    /** BUILD only. */
    val buildingId: String? = null,
    /** BUILD only: restores a structure's condition instead of building it. */
    val repair: Boolean = false,
)

data class Location(
    val id: String,
    val name: String,
    val description: String,
    /** GATHER and COMBAT activities found here. */
    val activityIds: List<String> = emptyList(),
    /** Stations here and their quality (max recipe tier they handle). */
    val stations: Map<Station, Int> = emptyMap(),
    val shops: Map<ShopType, Int> = emptyMap(),
    val hasBank: Boolean = false,
    val isTown: Boolean = false,
    /** Towns: size of a home lot, in build units. */
    val lotUnits: Int = 0,
    /** Outside towns: space for local facilities, in build units. */
    val buildUnits: Int = if (isTown) 0 else 6,
)

// ------------------------------------------------------------------------------------------ world graph

/** Hex terrain and how much harder each hex is to cross than road (DESIGN.md 17.1). */
enum class Terrain(val displayName: String, val code: Char, val cost: Double) {
    ROAD("road", 'R', 1.0),
    PLAINS("plains", 'P', 1.25),
    FOREST("forest", 'F', 1.5),
    HILLS("hills", 'H', 1.75),
    MOUNTAINS("mountains", 'M', 2.5),
    JUNGLE("jungle", 'J', 2.0),
    DESERT("desert", 'D', 1.75),
    SWAMP("swamp", 'S', 2.0),
}

/** A two-way route between locations, with the hexes of each terrain it crosses. */
data class RouteDef(val a: String, val b: String, val hexes: Map<Terrain, Int>) {
    /** Difficulty in road-hex equivalents. */
    val cost: Double get() = hexes.entries.sumOf { (t, n) -> t.cost * n }
    /** Real-world walking distance (before the developer travel scale). */
    val meters: Double get() = cost * Balance.METERS_PER_ROAD_HEX
    val summary: String get() = hexes.entries.joinToString(", ") { (t, n) -> "${n}${t.code}" }
    fun other(id: String): String = if (id == a) b else a
}

private data class OreDef(val key: String, val name: String, val level: Int, val tier: Int, val xp: Double, val value: Int)

/** A smithable or craftable piece. weight scales armor; cost is bars or hides. */
private data class PieceDef(
    val key: String,
    val name: String,
    val slot: EquipSlot,
    val levelOffset: Int,
    val cost: Int,
    val skill: Skill,
    val weight: Double = 0.0,
)

// ------------------------------------------------------------------------------------------ content

object GameData {
    const val COINS = "coins"
    const val BURNT_FOOD = "burnt_food"
    const val START_LOCATION_ID = "llano"
    /** Project location for house and wing builds: wherever the home is. */
    const val HOME = "@home"

    private val itemList = mutableListOf<Item>()
    private val equipmentList = mutableListOf<Equipment>()
    private val activityList = mutableListOf<Activity>()
    private val ammoList = mutableListOf<Ammo>()
    private val enemyList = mutableListOf<Enemy>()
    private val buildingList = mutableListOf<BuildingDef>()
    private val potionList = mutableListOf<PotionEffect>()

    private fun item(
        id: String,
        name: String,
        category: ItemCategory,
        tier: Int = 0,
        value: Int = 0,
        heal: Int = 0,
    ): String {
        itemList += Item(id, name, category, tier, value, heal)
        return id
    }

    private fun activity(a: Activity) {
        activityList += a
    }

    /** Bronze items have no level offset, so the tutorial can end with bronze tools. */
    private fun smithLevel(m: ToolMaterial, offset: Int): Int =
        (m.smithLevel + if (m == ToolMaterial.BRONZE) 0 else offset).coerceAtMost(XpTable.MAX_LEVEL)

    /** Split a full-set level bonus across pieces by material cost. */
    private fun share(set: Map<Skill, Double>, cost: Int, setCost: Int): Map<Skill, Double> =
        set.mapValues { it.value * cost / setCost }

    /** A failed smithing job returns about two-thirds of its bars as scrap (2 scrap = 1 bar). */
    private fun scrapFor(bars: Int): Int = (bars * 1.33).roundToInt().coerceAtLeast(1)

    private val woodValues = listOf(1, 2, 4, 7, 12, 20, 35, 60, 100)

    init {
        item(COINS, "Coins", ItemCategory.CURRENCY, value = 1)

        // ---------------------------------------------------------------- gemstones (found while mining)
        val gemFor = mapOf(
            "copper" to "amethyst", "tin" to "amethyst", "iron" to "ruby", "orichalcum" to "topaz",
            "mithral" to "sapphire", "adamantine" to "emerald", "draconium" to "diamond",
            "demonite" to "black_diamond", "aetherite" to "brilliant_diamond",
        )
        listOf(
            Triple("amethyst", "Amethyst", 20), Triple("ruby", "Ruby", 40), Triple("topaz", "Topaz", 70),
            Triple("sapphire", "Sapphire", 120), Triple("emerald", "Emerald", 200), Triple("diamond", "Diamond", 350),
            Triple("black_diamond", "Black diamond", 600), Triple("brilliant_diamond", "Brilliant diamond", 600),
        ).forEachIndexed { i, (id, name, value) -> item(id, name, ItemCategory.GEM, i + 1, value) }

        // ---------------------------------------------------------------- mining & ores
        listOf(
            OreDef("copper", "Copper", 1, 1, 17.5, 3),
            OreDef("tin", "Tin", 1, 1, 17.5, 3),
            OreDef("iron", "Iron", 15, 2, 35.0, 10),
            OreDef("coal", "Coal", 30, 3, 50.0, 15),
            OreDef("orichalcum", "Orichalcum", 40, 4, 65.0, 30),
            OreDef("mithral", "Mithral", 55, 5, 80.0, 60),
            OreDef("adamantine", "Adamantine", 70, 6, 95.0, 120),
            OreDef("draconium", "Draconium", 80, 7, 125.0, 250),
            OreDef("demonite", "Demonite", 90, 8, 150.0, 500),
            OreDef("aetherite", "Aetherite", 90, 8, 150.0, 500),
        ).forEach { o ->
            val ore = if (o.key == "coal") item("coal", "Coal", ItemCategory.ORE, o.tier, o.value)
            else item("${o.key}_ore", "${o.name} ore", ItemCategory.ORE, o.tier, o.value)
            activity(
                Activity(
                    "${o.key}_rock", "${o.name} rock", ActivityKind.GATHER, Skill.MINING, o.level, o.xp,
                    toolSlot = EquipSlot.PICKAXE, minToolTier = max(0, o.tier - 1),
                    outputs = listOf(Drop(ore)) +
                        (gemFor[o.key]?.let { listOf(Drop(it, 1, Balance.GEM_CHANCE)) } ?: emptyList()),
                )
            )
        }

        // ---------------------------------------------------------------- misc materials
        item("demon_ichor", "Demon ichor", ItemCategory.COMPONENT, 8, 200)
        item("aether_shard", "Aether shard", ItemCategory.COMPONENT, 8, 200)
        item("bones", "Bones", ItemCategory.COMPONENT, 0, 1)
        item("feather", "Feather", ItemCategory.COMPONENT, 0, 1)
        item("arrow_shaft", "Arrow shaft", ItemCategory.COMPONENT, 0)

        // ---------------------------------------------------------------- smelting, scrap & re-smelting
        val barInputs = mapOf(
            ToolMaterial.BRONZE to mapOf("copper_ore" to 1, "tin_ore" to 1),
            ToolMaterial.IRON to mapOf("iron_ore" to 1),
            ToolMaterial.STEEL to mapOf("iron_ore" to 1, "coal" to 1),
            ToolMaterial.ORICHALCUM to mapOf("orichalcum_ore" to 1, "coal" to 2),
            ToolMaterial.MITHRAL to mapOf("mithral_ore" to 1, "coal" to 4),
            ToolMaterial.ADAMANTINE to mapOf("adamantine_ore" to 1, "coal" to 6),
            ToolMaterial.DRACONIUM to mapOf("draconium_ore" to 1, "coal" to 8),
            ToolMaterial.DEMONITE to mapOf("demonite_ore" to 1, "coal" to 8, "demon_ichor" to 1),
            ToolMaterial.AETHERITE to mapOf("aetherite_ore" to 1, "coal" to 8, "aether_shard" to 1),
        )
        val smeltXp = mapOf(
            ToolMaterial.BRONZE to 6.2, ToolMaterial.IRON to 12.5, ToolMaterial.STEEL to 17.5,
            ToolMaterial.ORICHALCUM to 25.0, ToolMaterial.MITHRAL to 30.0, ToolMaterial.ADAMANTINE to 37.5,
            ToolMaterial.DRACONIUM to 50.0, ToolMaterial.DEMONITE to 60.0, ToolMaterial.AETHERITE to 60.0,
        )
        ToolMaterial.entries.filter { it.isMetal }.forEach { m ->
            item(m.barId, "${m.displayName} bar", ItemCategory.BAR, m.tier)
            item(m.scrapId, "${m.displayName} scrap", ItemCategory.SCRAP, m.tier)
            activity(
                Activity(
                    "smelt_${m.idPrefix}", "Smelt ${m.displayName.lowercase()} bar", ActivityKind.PROCESS,
                    Skill.SMITHING, m.smithLevel, smeltXp.getValue(m),
                    inputs = barInputs.getValue(m), outputs = listOf(Drop(m.barId)), station = Station.FURNACE,
                    tier = m.tier, failOutputs = listOf(Drop(m.scrapId)),
                )
            )
            activity(
                Activity(
                    "resmelt_${m.idPrefix}", "Re-smelt ${m.displayName.lowercase()} scrap", ActivityKind.PROCESS,
                    Skill.SMITHING, m.smithLevel, smeltXp.getValue(m) / 2,
                    inputs = mapOf(m.scrapId to 2), outputs = listOf(Drop(m.barId)), station = Station.FURNACE,
                    tier = m.tier, failOutputs = listOf(Drop(m.scrapId)),
                )
            )
        }

        // ---------------------------------------------------------------- woods & woodcutting
        Wood.entries.forEach { w ->
            item(w.logId, "${w.displayName} logs", ItemCategory.LOG, w.tier, woodValues[w.tier])
            activity(
                Activity(
                    "${w.id}_tree",
                    if (w == Wood.SCRAPWOOD) "Deadfall (scrapwood)" else "${w.displayName} tree",
                    ActivityKind.GATHER, Skill.WOODCUTTING, w.woodcuttingLevel, w.xp,
                    toolSlot = EquipSlot.AXE, minToolTier = max(0, w.tier - 1),
                    outputs = listOf(Drop(w.logId)),
                )
            )
        }

        // ---------------------------------------------------------------- tools, swords & metal armor
        val metalPieces = listOf(
            PieceDef("pickaxe", "pickaxe", EquipSlot.PICKAXE, 1, 1, Skill.MINING),
            PieceDef("axe", "axe", EquipSlot.AXE, 1, 1, Skill.WOODCUTTING),
            PieceDef("sword", "sword", EquipSlot.WEAPON, 2, 1, Skill.ATTACK),
            PieceDef("shield", "shield", EquipSlot.SHIELD, 4, 2, Skill.DEFENSE, weight = 1.5),
            PieceDef("helmet", "helmet", EquipSlot.HEAD, 6, 2, Skill.DEFENSE, weight = 1.0),
            PieceDef("platelegs", "platelegs", EquipSlot.LEGS, 8, 3, Skill.DEFENSE, weight = 1.5),
            PieceDef("platebody", "platebody", EquipSlot.BODY, 10, 5, Skill.DEFENSE, weight = 2.5),
        )
        val armorSetCost = metalPieces.filter { it.slot.isArmor }.sumOf { it.cost } // 12 bars
        val demoniteArmorSet = mapOf(Skill.STRENGTH to 8.0, Skill.ATTACK to 8.0, Skill.DEFENSE to -12.0)
        val aetheriteArmorSet = mapOf(Skill.AGILITY to 12.0)

        ToolMaterial.entries.forEach { m ->
            metalPieces.forEach { p ->
                if (p.slot.isArmor && !m.isMetal) return@forEach // no wooden armor
                val category = if (m.isMetal) ItemCategory.METAL_GEAR else ItemCategory.WOOD_GEAR
                val id = item("${m.idPrefix}_${p.key}", "${m.displayName} ${p.name}", category, m.tier)
                equipmentList += when (p.slot) {
                    EquipSlot.WEAPON -> {
                        val acc = 4 + 10 * m.tier
                        val pow = 3 + 9 * m.tier
                        Equipment(
                            id, p.slot, m.tier, m.multiplier, m.perk, p.skill, m.equipLevel,
                            accuracy = when (m) {
                                ToolMaterial.AETHERITE -> (acc * 1.25).roundToInt()
                                ToolMaterial.DEMONITE -> (acc * 0.9).roundToInt()
                                else -> acc
                            },
                            power = when (m) {
                                ToolMaterial.DEMONITE -> (pow * 1.25).roundToInt()
                                ToolMaterial.AETHERITE -> (pow * 0.9).roundToInt()
                                else -> pow
                            },
                        )
                    }
                    EquipSlot.SHIELD, EquipSlot.HEAD, EquipSlot.BODY, EquipSlot.LEGS -> Equipment(
                        id, p.slot, m.tier, 1.0, ToolPerk.NONE, p.skill, m.equipLevel,
                        armor = ((2 + 6 * m.tier) * p.weight).roundToInt(),
                        levelBonus = when (m) {
                            ToolMaterial.DEMONITE -> share(demoniteArmorSet, p.cost, armorSetCost)
                            ToolMaterial.AETHERITE -> share(aetheriteArmorSet, p.cost, armorSetCost)
                            else -> emptyMap()
                        },
                    )
                    else -> Equipment(id, p.slot, m.tier, m.multiplier, m.perk, p.skill, m.equipLevel)
                }
                if (m.isMetal) {
                    activity(
                        Activity(
                            "smith_$id", "Smith ${m.displayName.lowercase()} ${p.name}", ActivityKind.PROCESS,
                            Skill.SMITHING, smithLevel(m, p.levelOffset), 12.5 * m.tier * p.cost,
                            inputs = mapOf(m.barId to p.cost), outputs = listOf(Drop(id)), station = Station.ANVIL,
                            tier = m.tier, failOutputs = listOf(Drop(m.scrapId, scrapFor(p.cost))),
                        )
                    )
                } else {
                    activity(
                        Activity(
                            "craft_$id", "Carve wooden ${p.name}", ActivityKind.PROCESS, Skill.CRAFTING, 1, 10.0,
                            inputs = mapOf(Wood.SCRAPWOOD.logId to 2), outputs = listOf(Drop(id)),
                            failOutputs = listOf(Drop(Wood.SCRAPWOOD.logId)),
                        )
                    )
                }
            }
        }

        // ---------------------------------------------------------------- arrows (one ladder per metal)
        activity(
            Activity(
                "craft_arrow_shafts", "Whittle arrow shafts", ActivityKind.PROCESS, Skill.CRAFTING, 1, 5.0,
                inputs = mapOf(Wood.SCRAPWOOD.logId to 1), outputs = listOf(Drop("arrow_shaft", 10)),
                failOutputs = listOf(Drop("arrow_shaft", 5)),
            )
        )
        ToolMaterial.entries.filter { it.isMetal }.forEach { m ->
            val heads = item("${m.idPrefix}_arrowheads", "${m.displayName} arrowheads", ItemCategory.COMPONENT, m.tier)
            val arrows = item("${m.idPrefix}_arrow", "${m.displayName} arrow", ItemCategory.AMMO, m.tier)
            ammoList += Ammo(
                arrows, m.tier, power = 3 + 6 * m.tier,
                baseBreakChance = (0.45 - 0.05 * m.tier).coerceAtLeast(0.10),
            )
            activity(
                Activity(
                    "smith_$heads", "Smith ${m.displayName.lowercase()} arrowheads", ActivityKind.PROCESS,
                    Skill.SMITHING, smithLevel(m, 0), 12.5 * m.tier,
                    inputs = mapOf(m.barId to 1), outputs = listOf(Drop(heads, 15)), station = Station.ANVIL,
                    tier = m.tier, failOutputs = listOf(Drop(m.scrapId, scrapFor(1))),
                )
            )
            activity(
                Activity(
                    "craft_$arrows", "Fletch ${m.displayName.lowercase()} arrows", ActivityKind.PROCESS,
                    Skill.CRAFTING, m.smithLevel, 2.0 * m.tier * 10,
                    inputs = mapOf("arrow_shaft" to 10, "feather" to 10, heads to 10),
                    outputs = listOf(Drop(arrows, 10)),
                    tier = m.tier, failOutputs = listOf(Drop(heads, 5)),
                )
            )
        }

        // ---------------------------------------------------------------- foraging, bowstrings, bows
        item("flax", "Flax", ItemCategory.COMPONENT, 0, 1)
        item("sunleaf", "Sunleaf", ItemCategory.COMPONENT, 1, 4)
        item("bowstring", "Bowstring", ItemCategory.COMPONENT, 0)
        activity(Activity("flax_patch", "Flax patch", ActivityKind.GATHER, Skill.FORAGING, 1, 8.0, outputs = listOf(Drop("flax"))))
        activity(Activity("sunleaf_patch", "Sunleaf patch", ActivityKind.GATHER, Skill.FORAGING, 5, 12.0, outputs = listOf(Drop("sunleaf"))))
        activity(
            Activity(
                "craft_bowstring", "Spin bowstring", ActivityKind.PROCESS, Skill.CRAFTING, 1, 15.0,
                inputs = mapOf("flax" to 1), outputs = listOf(Drop("bowstring")),
            )
        )
        Wood.entries.forEach { w ->
            val id = item("${w.id}_shortbow", "${w.displayName} shortbow", ItemCategory.WOOD_GEAR, w.tier)
            equipmentList += Equipment(
                id, EquipSlot.WEAPON, w.tier, ToolMaterial.multiplierForTier(w.tier), ToolPerk.NONE,
                Skill.RANGED, w.rangedLevel, ranged = true,
                accuracy = 4 + 10 * w.tier, power = 2 + 4 * w.tier,
            )
            activity(
                Activity(
                    "craft_$id", "Craft ${w.displayName.lowercase()} shortbow", ActivityKind.PROCESS,
                    Skill.CRAFTING, w.craftingLevel, 10.0 + 15.0 * w.tier,
                    inputs = mapOf(w.logId to 2, "bowstring" to 1), outputs = listOf(Drop(id)),
                    station = if (w.tier == 0) null else Station.WORKBENCH,
                    tier = w.tier, failOutputs = listOf(Drop(Wood.SCRAPWOOD.logId)), // splintered wood
                )
            )
        }

        // ---------------------------------------------------------------- hides & leather armor
        val hideValues = listOf(4, 8, 14, 25, 40, 60, 150, 300)
        Hide.entries.forEach { item(it.itemId, it.displayName, ItemCategory.HIDE, it.tier, hideValues[it.tier]) }
        activity(
            Activity(
                "tan_hide", "Tan hide into leather", ActivityKind.PROCESS, Skill.CRAFTING, 15, 20.0,
                inputs = mapOf(Hide.HIDE.itemId to 1), outputs = listOf(Drop(Hide.LEATHER.itemId)),
                station = Station.TANNERY, tier = Hide.LEATHER.tier,
            )
        )
        val leatherPieces = listOf(
            PieceDef("coif", "coif", EquipSlot.HEAD, 0, 1, Skill.DEFENSE, weight = 1.0),
            PieceDef("chaps", "chaps", EquipSlot.LEGS, 2, 2, Skill.DEFENSE, weight = 1.5),
            PieceDef("body", "body", EquipSlot.BODY, 4, 3, Skill.DEFENSE, weight = 2.5),
        )
        val leatherSetCost = leatherPieces.sumOf { it.cost } // 6 hides
        val demonskinSet = mapOf(Skill.RANGED to 8.0, Skill.STRENGTH to 8.0, Skill.DEFENSE to -12.0)
        Hide.entries.forEach { h ->
            leatherPieces.forEach { p ->
                val id = item("${h.itemId}_${p.key}", "${h.displayName} ${p.name}", ItemCategory.LEATHER_GEAR, h.tier)
                equipmentList += Equipment(
                    id, p.slot, h.tier, 1.0, ToolPerk.NONE, Skill.DEFENSE, h.defenseLevel,
                    armor = ((2 + 6 * h.tier) * p.weight * 0.6).roundToInt(),
                    evasion = ((2 + 2 * h.tier) * p.weight).roundToInt(),
                    levelBonus = if (h == Hide.DEMONSKIN) share(demonskinSet, p.cost, leatherSetCost) else emptyMap(),
                )
                activity(
                    Activity(
                        "craft_$id", "Craft ${h.displayName.lowercase()} ${p.name}", ActivityKind.PROCESS,
                        Skill.CRAFTING, (h.craftingLevel + p.levelOffset).coerceAtMost(XpTable.MAX_LEVEL),
                        10.0 * (h.tier + 1) * p.cost,
                        inputs = mapOf(h.itemId to p.cost), outputs = listOf(Drop(id)),
                        tier = h.tier,
                    )
                )
            }
        }

        // ---------------------------------------------------------------- fishing, hunting, cooking
        item(BURNT_FOOD, "Burnt food", ItemCategory.JUNK)
        item("raw_shrimp", "Raw shrimp", ItemCategory.RAW_FOOD, 0, 2); item("shrimp", "Shrimp", ItemCategory.FOOD, 0, heal = 3)
        item("raw_bird", "Raw bird", ItemCategory.RAW_FOOD, 0, 2); item("roast_bird", "Roast bird", ItemCategory.FOOD, 0, heal = 3)
        item("raw_rabbit", "Raw rabbit", ItemCategory.RAW_FOOD, 1, 3); item("cooked_rabbit", "Cooked rabbit", ItemCategory.FOOD, 1, heal = 4)
        item("raw_beef", "Raw beef", ItemCategory.RAW_FOOD, 1, 3); item("beef", "Cooked beef", ItemCategory.FOOD, 1, heal = 5)
        item("raw_venison", "Raw venison", ItemCategory.RAW_FOOD, 2, 6); item("venison", "Venison", ItemCategory.FOOD, 2, heal = 6)
        item("raw_trout", "Raw trout", ItemCategory.RAW_FOOD, 2, 8); item("trout", "Trout", ItemCategory.FOOD, 2, heal = 7)

        activity(Activity("shrimp_spot", "Shrimp shallows", ActivityKind.GATHER, Skill.FISHING, 1, 10.0, outputs = listOf(Drop("raw_shrimp"))))
        activity(Activity("trout_spot", "Trout stream", ActivityKind.GATHER, Skill.FISHING, 20, 50.0, outputs = listOf(Drop("raw_trout"))))
        activity(
            Activity(
                "bird_snares", "Bird snares", ActivityKind.GATHER, Skill.HUNTING, 1, 12.0,
                outputs = listOf(Drop("feather", 5), Drop("raw_bird")),
            )
        )
        activity(
            Activity(
                "rabbit_warren", "Rabbit warren", ActivityKind.GATHER, Skill.HUNTING, 5, 18.0,
                outputs = listOf(Drop(Hide.FUR.itemId), Drop("raw_rabbit")),
            )
        )
        activity(
            Activity(
                "deer_trail", "Deer trail", ActivityKind.GATHER, Skill.HUNTING, 15, 40.0,
                outputs = listOf(Drop(Hide.HIDE.itemId), Drop("raw_venison")),
            )
        )

        fun cook(raw: String, cooked: String, name: String, level: Int, xp: Double, tier: Int, campfire: Boolean) = activity(
            Activity(
                "cook_$cooked", "Cook $name", ActivityKind.PROCESS, Skill.COOKING, level, xp,
                inputs = mapOf(raw to 1), outputs = listOf(Drop(cooked)),
                station = Station.RANGE, campfireOk = campfire, tier = tier,
                failOutputs = listOf(Drop(BURNT_FOOD)),
            )
        )
        cook("raw_shrimp", "shrimp", "shrimp", 1, 30.0, 0, campfire = true)
        cook("raw_bird", "roast_bird", "bird", 1, 30.0, 0, campfire = true)
        cook("raw_rabbit", "cooked_rabbit", "rabbit", 1, 30.0, 1, campfire = true)
        cook("raw_beef", "beef", "beef", 1, 30.0, 1, campfire = true)
        cook("raw_venison", "venison", "venison", 15, 60.0, 2, campfire = true)
        cook("raw_trout", "trout", "trout", 20, 70.0, 2, campfire = false)

        // ---------------------------------------------------------------- construction materials
        item("clay", "Clay", ItemCategory.COMPONENT, 0, 2)
        item("stone_block", "Stone block", ItemCategory.COMPONENT, 2, 6)
        item("gold_ore", "Gold ore", ItemCategory.ORE, 4, 40)
        item("gold_bar", "Gold bar", ItemCategory.BAR, 4)
        item("cloth", "Cloth", ItemCategory.COMPONENT, 1)
        item("silk_cloth", "Silk cloth", ItemCategory.COMPONENT, 5)
        activity(Activity("clay_pit", "Clay pit", ActivityKind.GATHER, Skill.FORAGING, 1, 10.0, outputs = listOf(Drop("clay"))))
        activity(
            Activity(
                "stone_quarry", "Stone quarry", ActivityKind.GATHER, Skill.MINING, 10, 25.0,
                toolSlot = EquipSlot.PICKAXE, minToolTier = 1, outputs = listOf(Drop("stone_block")),
            )
        )
        activity(
            Activity(
                "gold_rock", "Gold rock", ActivityKind.GATHER, Skill.MINING, 40, 65.0,
                toolSlot = EquipSlot.PICKAXE, minToolTier = 3, outputs = listOf(Drop("gold_ore")),
            )
        )
        activity(
            Activity(
                "smelt_gold", "Smelt gold bar", ActivityKind.PROCESS, Skill.SMITHING, 40, 22.5,
                inputs = mapOf("gold_ore" to 1), outputs = listOf(Drop("gold_bar")), station = Station.FURNACE, tier = 4,
            )
        )
        activity(
            Activity(
                "weave_cloth", "Weave cloth", ActivityKind.PROCESS, Skill.CRAFTING, 10, 25.0,
                inputs = mapOf("flax" to 3), outputs = listOf(Drop("cloth")), station = Station.WORKBENCH, tier = 1,
            )
        )
        activity(
            Activity(
                "weave_silk", "Weave silk cloth", ActivityKind.PROCESS, Skill.CRAFTING, 50, 80.0,
                inputs = mapOf(Hide.SPIDERSILK.itemId to 2), outputs = listOf(Drop("silk_cloth")),
                station = Station.WORKBENCH, tier = 5,
            )
        )
        Wood.entries.forEach { w ->
            val plank = item(w.plankId, "${w.displayName} plank", ItemCategory.COMPONENT, w.tier)
            activity(
                Activity(
                    "saw_${w.id}", "Saw ${w.displayName.lowercase()} planks", ActivityKind.PROCESS,
                    Skill.CRAFTING, w.craftingLevel, 5.0 + 5.0 * w.tier,
                    inputs = mapOf(w.logId to 1), outputs = listOf(Drop(plank)),
                    station = if (w.tier == 0) null else Station.SAWMILL, tier = w.tier,
                )
            )
        }
        ToolMaterial.entries.filter { it.isMetal }.forEach { m ->
            val nails = item(m.nailsId, "${m.displayName} nails", ItemCategory.COMPONENT, m.tier)
            activity(
                Activity(
                    "smith_$nails", "Smith ${m.displayName.lowercase()} nails", ActivityKind.PROCESS,
                    Skill.SMITHING, smithLevel(m, 0), 12.5 * m.tier,
                    inputs = mapOf(m.barId to 1), outputs = listOf(Drop(nails, 15)), station = Station.ANVIL,
                    tier = m.tier, failOutputs = listOf(Drop(m.scrapId, 1)),
                )
            )
        }

        // ---------------------------------------------------------------- buildings
        /** Materials for a tier 1-4 build: planks and nails of tier 2t-1, plus clay, stone, gold, silk. */
        fun tierMaterials(t: Int, scale: Int): Map<String, Int> {
            val wood = Wood.entries.first { it.tier == 2 * t - 1 }
            val metal = ToolMaterial.entries.first { it.tier == 2 * t - 1 }
            val m = mutableMapOf(wood.plankId to 10 * scale, metal.nailsId to 15 * scale)
            when (t) {
                1 -> m["clay"] = 10 * scale
                2 -> m["stone_block"] = 10 * scale
                3 -> { m["stone_block"] = 15 * scale; m["gold_bar"] = 3 * scale }
                else -> { m["stone_block"] = 20 * scale; m["gold_bar"] = 6 * scale; m["silk_cloth"] = 4 * scale }
            }
            return m
        }
        val roman = listOf("I", "II", "III", "IV")
        val wingLevels = listOf(10, 35, 60, 85)
        val facilityLevels = listOf(5, 30, 55, 80)
        val facilityNames = listOf("Rough", "Sturdy", "Fine", "Masterwork")

        buildingList += BuildingDef(
            "house", "House", BuildingKind.HOUSE, 0, 1,
            mapOf(Wood.SCRAPWOOD.plankId to 20, ToolMaterial.BRONZE.nailsId to 15, "clay" to 10),
            workXp = 300.0, size = 4,
        )
        for (t in 1..4) {
            val q = 2 * t
            fun wing(type: WingType, scale: Int = 1, stations: Map<Station, Int> = emptyMap(), slots: Int = 0, regen: Double = 1.0) {
                buildingList += BuildingDef(
                    "${type.name.lowercase()}_$t", "${type.displayName} ${roman[t - 1]}", BuildingKind.WING, t,
                    wingLevels[t - 1], tierMaterials(t, scale), workXp = 300.0 * t * t, size = 2,
                    wing = type, stations = stations, extraSlots = slots, regenMultiplier = regen,
                )
            }
            wing(WingType.STORAGE, slots = Balance.SLOTS_PER_STORAGE_TIER * t)
            wing(WingType.WORKSHOP, scale = 2, stations = mapOf(Station.FURNACE to q, Station.ANVIL to q, Station.WORKBENCH to q))
            wing(WingType.KITCHEN, stations = mapOf(Station.RANGE to q))
            wing(WingType.BEDROOM, regen = 1.0 + 0.5 * t)
            wing(WingType.STUDY, stations = mapOf(Station.ALCHEMY_LAB to q))
            wing(WingType.ALTAR, stations = mapOf(Station.ENCHANTING_ALTAR to q))
            Station.entries.forEach { st ->
                buildingList += BuildingDef(
                    "${st.name.lowercase()}_$t", "${facilityNames[t - 1]} ${st.displayName}", BuildingKind.FACILITY, t,
                    facilityLevels[t - 1], tierMaterials(t, 1), workXp = 200.0 * t * t, size = 3,
                    stations = mapOf(st to q),
                )
            }
        }
        buildingList.forEach { b ->
            activity(Activity("build_${b.id}", "Build ${b.name}", ActivityKind.BUILD, Skill.CONSTRUCTION, b.levelReq, 0.0, buildingId = b.id))
            activity(Activity("repair_${b.id}", "Repair ${b.name}", ActivityKind.BUILD, Skill.CONSTRUCTION, 1, 0.0, buildingId = b.id, repair = true))
        }

        // ---------------------------------------------------------------- alchemy: herbs, secondaries, potions
        // Herbs (Foraging), one per tier, spread across the map.
        listOf(
            Triple("bramblecap", "Bramblecap", 1) to 3,
            Triple("silverthistle", "Silverthistle", 20) to 8,
            Triple("riverreed", "Riverreed", 30) to 14,
            Triple("frostbloom", "Frostbloom", 45) to 25,
            Triple("emberroot", "Emberroot", 60) to 40,
            Triple("duskpetal", "Duskpetal", 75) to 70,
            Triple("voidmoss", "Voidmoss", 88) to 120,
        ).forEachIndexed { i, (herb, value) ->
            val (id, name, level) = herb
            val tier = if (i == 0) 0 else i + 1 // sunleaf (tier 1) already exists
            item(id, name, ItemCategory.COMPONENT, tier, value)
            activity(
                Activity(
                    "${id}_patch", "$name patch", ActivityKind.GATHER, Skill.FORAGING, level, 10.0 + 8.0 * tier,
                    outputs = listOf(Drop(id)),
                )
            )
        }
        // Secondaries: monster drops (added to drop tables below).
        item("rat_tail", "Rat tail", ItemCategory.COMPONENT, 0, 2)
        item("goblin_tooth", "Goblin tooth", ItemCategory.COMPONENT, 1, 4)
        item("smoke_powder", "Smoke powder", ItemCategory.COMPONENT, 2, 12)
        item("spider_venom", "Spider venom", ItemCategory.COMPONENT, 5, 40)
        item("dragon_scale", "Dragon scale", ItemCategory.COMPONENT, 7, 120)
        item("vial", "Empty vial", ItemCategory.COMPONENT, 0, 2)

        /** A potion recipe: herb + secondary + vial at an alchemy lab (low tiers also over a campfire). */
        fun potion(
            id: String, name: String, level: Int, tier: Int, xp: Double, inputs: Map<String, Int>, effect: PotionEffect,
        ) {
            item(id, name, ItemCategory.POTION, tier)
            potionList += effect
            activity(
                Activity(
                    "brew_$id", "Brew ${name.lowercase()}", ActivityKind.PROCESS, Skill.ALCHEMY, level, xp,
                    inputs = inputs + ("vial" to 1), outputs = listOf(Drop(id)),
                    station = Station.ALCHEMY_LAB, campfireOk = tier <= 1, tier = tier,
                    failOutputs = listOf(Drop("vial")), // the vial survives a botched brew
                )
            )
        }
        val gather = SkillCategory.GATHERING
        val process = SkillCategory.PROCESSING
        potion("foragers_draught", "Forager's draught", 1, 0, 20.0, mapOf("bramblecap" to 1),
            PotionEffect("foragers_draught", "gather_xp", 300.0, xpBoost = mapOf(gather to 0.10)))
        potion("strength_potion", "Strength potion", 5, 1, 30.0, mapOf("sunleaf" to 1, "rat_tail" to 1),
            PotionEffect("strength_potion", "strength", 300.0, levelBoost = mapOf(Skill.STRENGTH to 3.0)))
        potion("attack_potion", "Attack potion", 10, 1, 35.0, mapOf("sunleaf" to 1, "goblin_tooth" to 1),
            PotionEffect("attack_potion", "attack", 300.0, levelBoost = mapOf(Skill.ATTACK to 3.0)))
        potion("stride_tonic", "Stride tonic", 15, 1, 40.0, mapOf("sunleaf" to 1, "feather" to 3),
            PotionEffect("stride_tonic", "travel", 400.0, travelMultiplier = 1.2))
        potion("defense_potion", "Defense potion", 20, 2, 45.0, mapOf("silverthistle" to 1, "bones" to 2),
            PotionEffect("defense_potion", "defense", 300.0, levelBoost = mapOf(Skill.DEFENSE to 3.0)))
        potion("artisans_brew", "Artisan's brew", 25, 2, 50.0, mapOf("silverthistle" to 1, "sunleaf" to 1),
            PotionEffect("artisans_brew", "process_xp", 500.0, xpBoost = mapOf(process to 0.10)))
        potion("rangers_draught", "Ranger's draught", 30, 3, 60.0, mapOf("riverreed" to 1, "smoke_powder" to 1),
            PotionEffect("rangers_draught", "ranged", 400.0, levelBoost = mapOf(Skill.RANGED to 4.0)))
        potion("prospectors_elixir", "Prospector's elixir", 40, 4, 75.0, mapOf("frostbloom" to 1, "gold_ore" to 1),
            PotionEffect("prospectors_elixir", "gather_xp", 600.0, xpBoost = mapOf(gather to 0.20)))
        potion("warriors_draught", "Warrior's draught", 50, 5, 90.0, mapOf("frostbloom" to 1, "spider_venom" to 1),
            PotionEffect("warriors_draught", "warrior", 500.0, levelBoost = mapOf(Skill.ATTACK to 6.0, Skill.STRENGTH to 6.0)))
        potion("fortitude_elixir", "Fortitude elixir", 60, 6, 110.0, mapOf("emberroot" to 1, "dragon_scale" to 1),
            PotionEffect("fortitude_elixir", "defense", 500.0, levelBoost = mapOf(Skill.DEFENSE to 6.0, Skill.AGILITY to 3.0)))
        potion("wanderers_elixir", "Wanderer's elixir", 70, 6, 120.0, mapOf("duskpetal" to 1, "emberroot" to 1),
            PotionEffect("wanderers_elixir", "travel", 1_000.0, travelMultiplier = 1.5))
        potion("dragonfire_draught", "Dragonfire draught", 75, 7, 140.0, mapOf("duskpetal" to 1, "dragon_scale" to 1),
            PotionEffect("dragonfire_draught", "ranged", 600.0, levelBoost = mapOf(Skill.RANGED to 8.0, Skill.STRENGTH to 6.0)))
        potion("demons_fury", "Demon's fury", 85, 8, 160.0, mapOf("voidmoss" to 1, "demon_ichor" to 1),
            PotionEffect("demons_fury", "warrior", 600.0,
                levelBoost = mapOf(Skill.ATTACK to 8.0, Skill.STRENGTH to 8.0, Skill.DEFENSE to -4.0)))

        // Tanning oil fills the gap in the hide ladder: leather -> tough leather -> studded leather.
        item("tanning_oil", "Tanning oil", ItemCategory.COMPONENT, 3)
        activity(
            Activity(
                "brew_tanning_oil", "Brew tanning oil", ActivityKind.PROCESS, Skill.ALCHEMY, 25, 40.0,
                inputs = mapOf("riverreed" to 1, "bones" to 2, "vial" to 1), outputs = listOf(Drop("tanning_oil")),
                station = Station.ALCHEMY_LAB, tier = 3, failOutputs = listOf(Drop("vial")),
            )
        )
        activity(
            Activity(
                "harden_leather", "Harden leather", ActivityKind.PROCESS, Skill.CRAFTING, 25, 35.0,
                inputs = mapOf(Hide.LEATHER.itemId to 1, "tanning_oil" to 1),
                outputs = listOf(Drop(Hide.TOUGH_LEATHER.itemId)), station = Station.TANNERY, tier = 3,
            )
        )
        activity(
            Activity(
                "stud_leather", "Stud leather", ActivityKind.PROCESS, Skill.CRAFTING, 35, 50.0,
                inputs = mapOf(Hide.TOUGH_LEATHER.itemId to 1, ToolMaterial.IRON.nailsId to 5),
                outputs = listOf(Drop(Hide.STUDDED_LEATHER.itemId)), station = Station.WORKBENCH, tier = 4,
            )
        )

        // ---------------------------------------------------------------- enemies
        listOf(
            Enemy("giant_rat", "Giant rat", 2, hp = 5, attack = 1, agility = 1, armor = 0, maxHit = 1, interval = 4.0,
                drops = listOf(Drop("bones"), Drop("rat_tail", 1, 0.5))),
            Enemy("cow", "Cow", 2, hp = 8, attack = 1, agility = 1, armor = 2, maxHit = 1, interval = 4.0,
                drops = listOf(Drop("bones"), Drop(Hide.HIDE.itemId), Drop("raw_beef"))),
            Enemy("goblin", "Goblin", 5, hp = 8, attack = 3, agility = 3, armor = 4, maxHit = 1, interval = 3.0,
                drops = listOf(
                    Drop("bones"), Drop(COINS, 5, 0.5), Drop("goblin_tooth", 1, 0.4), Drop("copper_ore", 2, 0.10),
                    Drop("bronze_arrow", 5, 0.10), Drop("bronze_sword", 1, 0.02),
                )),
            Enemy("bandit_archer", "Bandit archer", 18, hp = 18, attack = 15, agility = 12, armor = 10, maxHit = 3, interval = 2.4,
                rangedAttacker = true,
                drops = listOf(
                    Drop("bones"), Drop(COINS, 15, 0.6), Drop("smoke_powder", 1, 0.4), Drop("iron_arrow", 8, 0.25),
                    Drop("feather", 10, 0.3), Drop("fir_shortbow", 1, 0.02),
                )),
            Enemy("giant_spider", "Giant spider", 45, hp = 45, attack = 40, agility = 35, armor = 40, maxHit = 7, interval = 2.4,
                drops = listOf(Drop(Hide.SPIDERSILK.itemId, 1, 0.5), Drop("spider_venom", 1, 0.5), Drop(COINS, 40, 0.3))),
            Enemy("young_dragon", "Young dragon", 75, hp = 90, attack = 70, agility = 50, armor = 120, maxHit = 14, interval = 3.0,
                rangedAttacker = true, // fire breath
                drops = listOf(Drop("bones"), Drop(Hide.DRAGONHIDE.itemId), Drop("dragon_scale", 1, 0.6), Drop(COINS, 200, 0.5))),
            Enemy("lesser_demon", "Lesser demon", 85, hp = 100, attack = 80, agility = 70, armor = 100, maxHit = 16, interval = 2.4,
                drops = listOf(
                    Drop("bones"), Drop(COINS, 300, 0.5), Drop("demon_ichor", 1, 0.25), Drop(Hide.DEMONSKIN.itemId, 1, 0.10),
                )),
        ).forEach { e ->
            enemyList += e
            activity(
                Activity(e.id, e.name, ActivityKind.COMBAT, null, 1, 0.0, toolSlot = EquipSlot.WEAPON, outputs = e.drops)
            )
        }
    }

    val equipment: Map<String, Equipment> = equipmentList.associateBy { it.itemId }
    val activities: Map<String, Activity> = activityList.associateBy { it.id }
    val ammo: Map<String, Ammo> = ammoList.associateBy { it.itemId }
    val enemies: Map<String, Enemy> = enemyList.associateBy { it.id }
    val buildings: Map<String, BuildingDef> = buildingList.associateBy { it.id }
    val potions: Map<String, PotionEffect> = potionList.associateBy { it.itemId }

    /**
     * Item values: raw items are set by hand; anything made is worth 1.2× its inputs (per unit of
     * output), propagated through recipe chains. Scrap is worth 40% of its bar. Food heals for value.
     */
    val items: Map<String, Item> = run {
        val value = itemList.associate { it.id to it.value }.toMutableMap()
        val recipes = activityList.filter { it.kind == ActivityKind.PROCESS && !it.id.startsWith("resmelt_") }
        repeat(8) {
            for (r in recipes) {
                val out = r.outputs.firstOrNull() ?: continue
                val inputValue = r.inputs.entries.sumOf { (id, qty) -> (value[id] ?: 0) * qty }
                val derived = ceil(inputValue * 1.2 / out.quantity).toInt()
                if (derived > (value[out.itemId] ?: 0)) value[out.itemId] = derived
            }
        }
        ToolMaterial.entries.filter { it.isMetal }.forEach { m ->
            value[m.scrapId] = ((value[m.barId] ?: 0) * 0.4).roundToInt().coerceAtLeast(1)
        }
        itemList.associate { it.id to it.copy(value = value[it.id] ?: it.value) }
    }

    val starterGear: Map<EquipSlot, String> = mapOf(
        EquipSlot.PICKAXE to "wooden_pickaxe",
        EquipSlot.AXE to "wooden_axe",
        EquipSlot.WEAPON to "wooden_sword",
    )

    /**
     * TEMPORARY: the old placeholder map's content, moved onto Hilonde locations at similar
     * distances from Llano until each location's resources and services are designed.
     * Names come from the route data; every other Hilonde location starts empty.
     */
    private val placeholderContent: Map<String, Location> = listOf(
        Location(
            "llano", "Ashford", "A riverside town with a bank, forge and kitchens.",
            listOf("shrimp_spot", "scrapwood_tree", "flax_patch", "bird_snares"),
            stations = mapOf(
                Station.FURNACE to 2, Station.ANVIL to 2, Station.RANGE to 2, Station.WORKBENCH to 2, Station.ALCHEMY_LAB to 2,
            ),
            shops = mapOf(ShopType.GENERAL to 1, ShopType.SMITHY to 1, ShopType.BAKERY to 1),
            hasBank = true, isTown = true, lotUnits = 12,
        ),
        Location(
            "qadu_march", "Brindle Hollow", "Copper and tin outcrops, light woods and some pests.",
            listOf(
                "copper_rock", "tin_rock", "scrapwood_tree", "cedar_tree", "clay_pit", "bramblecap_patch",
                "rabbit_warren", "bird_snares", "giant_rat", "goblin",
            ),
        ),
        Location(
            "waltin_stronghold", "Millbrook", "A mill town on a trout stream, known for its tannery. Bandits lurk on the road.",
            listOf("trout_spot", "fir_tree", "teak_tree", "sunleaf_patch", "clay_pit", "deer_trail", "cow", "bandit_archer"),
            stations = mapOf(
                Station.RANGE to 3, Station.WORKBENCH to 3, Station.TANNERY to 3, Station.SAWMILL to 3, Station.ALCHEMY_LAB to 3,
            ),
            shops = mapOf(ShopType.GENERAL to 2, ShopType.BAKERY to 2, ShopType.BAR to 2),
            isTown = true, lotUnits = 10,
        ),
        Location(
            "twilight_vale", "Ironvale Quarry", "Iron and coal seams with a mining-camp furnace.",
            listOf("iron_rock", "coal_rock", "stone_quarry", "fir_tree", "silverthistle_patch", "cow"),
            stations = mapOf(Station.FURNACE to 3),
        ),
        Location(
            "imperial_city_of_gabrycg", "Kestrel Harbor", "A busy port with every kind of workshop.",
            listOf("trout_spot", "oak_tree", "maple_tree", "riverreed_patch"),
            // Top-quality stations here until Construction lets players build their own.
            stations = mapOf(
                Station.FURNACE to 8, Station.ANVIL to 8, Station.RANGE to 6, Station.WORKBENCH to 8,
                Station.TANNERY to 7, Station.SAWMILL to 8, Station.ALCHEMY_LAB to 6,
            ),
            shops = mapOf(ShopType.GENERAL to 4, ShopType.SMITHY to 4, ShopType.BAKERY to 4, ShopType.BAR to 4),
            hasBank = true, isTown = true, lotUnits = 16,
        ),
        Location(
            "nulbundush_mountains", "Ember Peaks", "High mountain seams of orichalcum and mithral, webbed with spider nests.",
            listOf(
                "orichalcum_rock", "mithral_rock", "gold_rock", "coal_rock", "stone_quarry", "maple_tree", "hickory_tree",
                "frostbloom_patch", "emberroot_patch", "giant_spider",
            ),
        ),
        Location(
            "mountains_of_madness", "Dragon's Maw", "Scorched badlands where the rarest ores surface.",
            listOf(
                "adamantine_rock", "draconium_rock", "demonite_rock", "aetherite_rock",
                "bloodwood_tree", "ebony_tree", "duskpetal_patch", "voidmoss_patch", "young_dragon", "lesser_demon",
            ),
            stations = mapOf(Station.ENCHANTING_ALTAR to 8),
        ),
    ).associateBy { it.id }

    val routes: List<RouteDef> = HilondeRoutes.routes

    /** Every Hilonde location; placeholder content where it's been placed, empty otherwise. */
    val locations: Map<String, Location> = HilondeRoutes.names.mapValues { (id, name) ->
        placeholderContent[id]?.copy(name = name) ?: Location(id, name, "")
    }

    /** Routes leaving each location. */
    val neighbors: Map<String, List<RouteDef>> =
        routes.flatMap { listOf(it.a to it, it.b to it) }.groupBy({ it.first }, { it.second })

    fun route(a: String, b: String): RouteDef? = neighbors[a]?.firstOrNull { it.other(a) == b }

    /**
     * Cheapest path by route cost (Dijkstra). [routeOk] filters usable routes (e.g. the Agility
     * limit); [viaOk] filters locations that may be passed *through* (the ends are always allowed).
     * Returns the stops from [from] to [to] inclusive, and the total cost, or null if unreachable.
     */
    fun shortestPath(
        from: String,
        to: String,
        routeOk: (RouteDef) -> Boolean = { true },
        viaOk: (String) -> Boolean = { true },
    ): Pair<List<String>, Double>? {
        if (from == to) return listOf(from) to 0.0
        val best = hashMapOf(from to 0.0)
        val prev = hashMapOf<String, String>()
        val queue = java.util.PriorityQueue<Pair<Double, String>>(compareBy { it.first })
        queue += 0.0 to from
        while (queue.isNotEmpty()) {
            val (d, x) = queue.poll()
            if (d > (best[x] ?: Double.MAX_VALUE)) continue
            if (x == to) break
            if (x != from && !viaOk(x)) continue // can arrive here but not pass through
            for (r in neighbors[x].orEmpty()) {
                if (!routeOk(r)) continue
                val y = r.other(x)
                val nd = d + r.cost
                if (nd < (best[y] ?: Double.MAX_VALUE)) {
                    best[y] = nd; prev[y] = x; queue += nd to y
                }
            }
        }
        val total = best[to] ?: return null
        val path = generateSequence(to) { prev[it] }.toList().asReversed()
        return path to total
    }

    /**
     * Demonite tools: gathered item -> the recipe that auto-processes it (one unit of it plus
     * other ingredients from the inventory). Lowest-level recipe wins.
     */
    val autoProcessRecipes: Map<String, Activity> =
        activities.values
            .filter { it.kind == ActivityKind.PROCESS && it.station in setOf(Station.FURNACE, Station.RANGE, Station.SAWMILL) }
            .filterNot { it.id.startsWith("resmelt_") }
            .flatMap { recipe -> recipe.inputs.filterValues { it == 1 }.keys.map { input -> input to recipe } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, recipes) -> recipes.minBy { it.levelReq } }

    /** What a shop of this type and tier stocks, cheapest first. */
    fun shopStock(type: ShopType, tier: Int): List<Item> =
        items.values.filter { type.sells(it) && it.tier <= tier && it.value > 0 }.sortedBy { it.value }

    fun sellPrice(item: Item): Long =
        if (item.value <= 0) 0L else (item.value * Balance.SHOP_BUYS_AT).toLong().coerceAtLeast(1L)

    fun itemName(id: String): String = items[id]?.name ?: id

    /** Walking meters along the cheapest path (ignoring the Agility limit). For lot prices and moving. */
    fun pathMeters(fromId: String, toId: String): Double =
        (shortestPath(fromId, toId)?.second ?: 0.0) * Balance.METERS_PER_ROAD_HEX
}
