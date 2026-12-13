package com.fitquest.game

/** Special effect on top-tier gathering tools (DESIGN.md section 19). */
enum class ToolPerk { NONE, AUTO_PROCESS, DOUBLE_YIELD }

/**
 * Metal ladder for tools, weapons and armor. Wood is tier 0 (the starting tier).
 * Demonite and Aetherite share the top tier as sidegrades.
 */
enum class ToolMaterial(
    val displayName: String,
    val idPrefix: String,
    val tier: Int,
    /** Smithing level to smelt the bar; base level for smithed items. */
    val smithLevel: Int,
    /** Level needed in the item's skill to equip it. */
    val equipLevel: Int,
    /** Applies to XP rate and material yield. */
    val multiplier: Double,
    val perk: ToolPerk = ToolPerk.NONE,
) {
    WOOD("Wooden", "wooden", 0, 1, 1, 1.00),
    BRONZE("Bronze", "bronze", 1, 1, 1, 1.10),
    IRON("Iron", "iron", 2, 15, 5, 1.20),
    STEEL("Steel", "steel", 3, 30, 10, 1.35),
    ORICHALCUM("Orichalcum", "orichalcum", 4, 40, 20, 1.50),
    MITHRAL("Mithral", "mithral", 5, 50, 30, 1.70),
    ADAMANTINE("Adamantine", "adamantine", 6, 70, 40, 1.90),
    DRACONIUM("Draconium", "draconium", 7, 80, 60, 2.20),
    DEMONITE("Demonite", "demonite", 8, 90, 75, 2.50, ToolPerk.AUTO_PROCESS),
    AETHERITE("Aetherite", "aetherite", 8, 90, 75, 2.50, ToolPerk.DOUBLE_YIELD);

    val isMetal: Boolean get() = this != WOOD
    val barId: String get() = "${idPrefix}_bar"
    val scrapId: String get() = "${idPrefix}_scrap"
    val nailsId: String get() = "${idPrefix}_nails"

    companion object {
        fun multiplierForTier(tier: Int): Double = entries.first { it.tier == tier }.multiplier
    }
}

/** Wood ladder: logs, bows, planks, campfire fuel. Each tier lines up with a metal tier. */
enum class Wood(
    val displayName: String,
    val tier: Int,
    val woodcuttingLevel: Int,
    val craftingLevel: Int,
    val rangedLevel: Int,
    val xp: Double,
) {
    SCRAPWOOD("Scrapwood", 0, 1, 1, 1, 20.0),
    CEDAR("Cedar", 1, 10, 5, 1, 30.0),
    FIR("Fir", 2, 20, 15, 5, 45.0),
    TEAK("Teak", 3, 30, 25, 10, 60.0),
    OAK("Oak", 4, 40, 35, 20, 75.0),
    MAPLE("Maple", 5, 50, 45, 30, 95.0),
    HICKORY("Hickory", 6, 60, 55, 40, 115.0),
    BLOODWOOD("Bloodwood", 7, 75, 70, 60, 150.0),
    EBONY("Ebony", 8, 90, 85, 75, 190.0);

    val id: String get() = name.lowercase()
    val logId: String get() = "${id}_logs"
    val plankId: String get() = "${id}_plank"
    /** Campfire actions one log fuels. Better wood burns longer. */
    val actionsPerLog: Int get() = 5 + 2 * tier
}

/** Hide ladder for ranged armor. Items only for now; recipes arrive with armor. */
enum class Hide(val displayName: String, val tier: Int, val craftingLevel: Int, val defenseLevel: Int) {
    FUR("Fur", 0, 1, 1),
    HIDE("Hide", 1, 5, 1),
    LEATHER("Leather", 2, 15, 5),
    TOUGH_LEATHER("Tough leather", 3, 25, 10),
    STUDDED_LEATHER("Studded leather", 4, 35, 20),
    SPIDERSILK("Spidersilk", 5, 50, 35),
    DRAGONHIDE("Dragonhide", 6, 70, 55),
    DEMONSKIN("Demonskin", 7, 85, 75);

    val itemId: String get() = name.lowercase()
}
