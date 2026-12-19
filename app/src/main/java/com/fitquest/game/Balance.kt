package com.fitquest.game

/**
 * All tuning knobs in one place. Future difficulty settings can scale these.
 *
 * Calibration target: 1,000 ACTIVE kcal with base (wooden) tools takes a skill from level 1 to 15.
 * Resting kcal (total minus active) still earn XP, at 1/ACTIVE_MULTIPLIER the rate.
 */
object Balance {
    // ---- calories -> XP
    const val CALIBRATION_ACTIVE_KCAL = 1_000.0
    const val CALIBRATION_TARGET_LEVEL = 15
    const val ACTIVE_MULTIPLIER = 10.0

    val XP_PER_ACTIVE_KCAL: Double =
        XpTable.xpForLevel(CALIBRATION_TARGET_LEVEL) / CALIBRATION_ACTIVE_KCAL // ≈ 2.411
    val XP_PER_RESTING_KCAL: Double = XP_PER_ACTIVE_KCAL / ACTIVE_MULTIPLIER    // ≈ 0.241

    fun xpFromEnergy(restingKcal: Double, activeKcal: Double): Double =
        restingKcal * XP_PER_RESTING_KCAL + activeKcal * XP_PER_ACTIVE_KCAL

    // ---- Health XP sources (DESIGN.md 3.6)
    const val HEALTH_FROM_STRENGTH = 1.0 / 3.0
    const val HEALTH_FROM_AGILITY = 1.0 / 4.0
    const val HEALTH_PER_DAMAGE_TAKEN = 2.0 // used once the combat simulator lands

    // ---- combat (DESIGN.md section 3)
    /** Fight time bought per XP of budget: 1,000 active kcal ≈ 1 hour of fighting. */
    const val COMBAT_SECONDS_PER_XP = 1.5
    /** HP regen per second, in and out of combat: flat + fraction of max HP. */
    const val HP_REGEN_FLAT = 0.1
    const val HP_REGEN_FRACTION = 0.002
    const val ENEMY_RESPAWN_SECONDS = 2.0
    const val EAT_DELAY_SECONDS = 1.8
    const val ARMOR_CONSTANT = 200.0
    const val ARMOR_PEN_PER_STRENGTH = 0.004
    const val MIN_HIT_CONSTANT = 50.0
    const val AGILITY_SPEED_DIVISOR = 250.0
    const val MIN_ATTACK_INTERVAL = 0.6
    const val ARROW_BREAK_RANGED_DIVISOR = 200.0

    // ---- world (DESIGN.md 17)
    /** Real-world walking meters per road hex (one hex = 5 miles in Hilonde). */
    const val METERS_PER_ROAD_HEX = 100.0

    /**
     * Longest single route (in road-hex equivalents) the player can take at an Agility level.
     * 12 at level 1, every route (107) open by level 90.
     */
    fun maxRouteCost(agilityLevel: Int): Double {
        val l = agilityLevel.coerceIn(1, 90)
        return 12.0 + 95.0 * Math.pow((l - 1) / 89.0, 1.5)
    }

    // ---- travel
    const val CARDIO_TRAVEL_METERS_PER_MINUTE = 80.0
    const val STATIONARY_DISTANCE_THRESHOLD_M = 50.0
    const val CARDIO_CLAIM_WINDOW_DAYS = 7L

    // ---- mining
    /** Chance per ore mined to also find the deposit's gemstone. */
    const val GEM_CHANCE = 0.02

    // ---- tool perks (demonite / aetherite)
    const val PERK_PROC_CHANCE = 0.15

    // ---- production failure (DESIGN.md 5.7)
    const val FAIL_BASE_CHANCE = 0.45
    const val FAIL_DROP_PER_LEVEL = 0.025
    const val FAIL_DROP_PER_STATION_TIER = 0.05

    // ---- gathering failure: fishing catches carp (DESIGN.md 23)
    const val GATHER_FAIL_BASE_CHANCE = 0.35
    const val GATHER_FAIL_DROP_PER_LEVEL = 0.015
    /** Reached 20 levels over the spot. */
    const val GATHER_FAIL_MIN_CHANCE = 0.05
    /** A campfire counts as a station this many tiers below the recipe. */
    const val CAMPFIRE_TIER_PENALTY = 2

    // ---- shops
    const val SHOP_BUYS_AT = 0.4

    // ---- inventory
    const val BASE_INVENTORY_SLOTS = 16
    const val SLOTS_PER_STORAGE_TIER = 4
    const val GROUND_ITEM_LIFETIME_MS = 24L * 60 * 60 * 1000

    // ---- job queue: 2 slots, +1 per 100 total levels, max 16
    const val BASE_QUEUE_SLOTS = 2
    const val TOTAL_LEVELS_PER_QUEUE_SLOT = 100
    const val MAX_QUEUE_SLOTS = 16

    // ---- construction (DESIGN.md sections 5, 11, 13)
    const val LOT_BASE_PRICE = 500L
    const val LOT_PRICE_PER_KM = 250L
    /** Construction level thresholds and footprint multipliers (section 11). */
    val FOOTPRINT_STEPS: List<Pair<Int, Double>> = listOf(99 to 0.5, 75 to 0.6, 50 to 0.7, 25 to 0.85, 1 to 1.0)
    /** Teardown returns this fraction of materials, plus a bit per Construction level. */
    const val TEARDOWN_RETURN_BASE = 0.2
    const val TEARDOWN_RETURN_PER_LEVEL = 0.005
    const val TEARDOWN_RETURN_MAX = 0.7
    /** Upkeep: structures lose 1% condition per this much effort (active kcal + resting kcal / 10). */
    const val EFFORT_PER_CONDITION_PERCENT = 200.0
    /** Repairs cost this fraction of the original materials and work. */
    const val REPAIR_FRACTION = 0.25

    // ---- action log shown on the status card
    const val RESULT_LOG_SIZE = 25

    // ---- welcome back
    const val WELCOME_BACK_AFTER_MS = 8L * 60 * 60 * 1000
}
