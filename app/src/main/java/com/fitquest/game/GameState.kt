package com.fitquest.game

import kotlinx.serialization.Serializable

/** Whole save game. Stored as one JSON blob (idle-game style), updated atomically. */
@Serializable
data class GameState(
    val version: Int = SAVE_VERSION,
    /** Health data before this instant is never credited. */
    val startedAtEpochMs: Long = 0,
    val xp: Map<Skill, Double> = defaultXp(),

    // ---- world
    val locationId: String = GameData.START_LOCATION_ID,
    val travel: Travel? = null,
    /** Locations the player has visited (their neighbors are "known"). */
    val discovered: Set<String> = setOf(GameData.START_LOCATION_ID),

    // ---- what calories go toward
    /** Player's pick when the queue has nothing runnable. null = auto (lowest skill). */
    val selectedActivityId: String? = null,
    val queue: List<Job> = emptyList(),
    val meleeStyle: CombatStyle = CombatStyle.LIGHT,
    val rangedStyle: CombatStyle = CombatStyle.MEDIUM,
    /** The most recent action outcomes (newest last), for the status card. */
    val recentResults: List<ActionResult> = emptyList(),
    /** Fractional progress toward the next action, keyed by activity id. */
    val actionCarry: Map<String, Double> = emptyMap(),
    /** Campfire actions left on the current fire. */
    val fuelCarry: Double = 0.0,

    // ---- combat
    /** Health points currently missing (0 = full). Max HP is the Health level. */
    val hpMissing: Double = 0.0,
    /** An enemy left mid-fight at the end of the last sync. */
    val fight: Fight? = null,
    /** Eat when HP falls below this fraction of max. */
    val autoEatThreshold: Double = 0.5,
    val defeatOption: DefeatOption = DefeatOption.SWITCH_TO_SKILLING,
    /** After a defeat with SWITCH_TO_SKILLING, combat waits until HP is full again. */
    val recovering: Boolean = false,

    // ---- items
    val coins: Long = 0,
    val equipped: Map<EquipSlot, String> = GameData.starterGear,
    val inventory: Map<String, Long> = emptyMap(),
    val bank: Map<String, Long> = emptyMap(),
    val ground: List<GroundStack> = emptyList(),

    // ---- construction
    /** The player's home: a lot bought in a town, plus the house and wings built on it. */
    val home: Home? = null,
    /** Local facilities built outside towns, by location id. */
    val facilities: Map<String, List<Structure>> = emptyMap(),
    /** Builds and repairs in progress. */
    val projects: List<Project> = emptyList(),
    /** A home move in progress (locked trip). */
    val move: Move? = null,

    // ---- potions
    /** Active potion effects, each with the effort left before it wears off. */
    val buffs: List<Buff> = emptyList(),

    // ---- developer options (debug builds only)
    /** Multiplies every new trip's distance. 1.0 = real distances. */
    val devTravelScale: Double = 1.0,
    /** Atlas routes through undiscovered places: true = show them as "???", false = avoid them. */
    val devAtlasShowUnknown: Boolean = true,
    /** World tab layout: false = collapsible lists, true = icon buttons (DESIGN.md 24). */
    val actionButtons: Boolean = false,

    // ---- quests
    val quest: QuestState? = QuestState(Quests.FIRST),
    val completedQuests: Set<String> = emptySet(),

    // ---- health sync bookkeeping
    /** True once Health Connect access was granted and a sync ran. */
    val healthLinked: Boolean = false,
    /** Health totals already credited, keyed by ISO local date. Lets late-syncing watch data still count. */
    val ledger: Map<String, DayLedger> = emptyMap(),
    /** Health Connect exercise-session ids already converted to travel. */
    val appliedSessionIds: Set<String> = emptySet(),
    val lastSyncEpochMs: Long = 0,

    // ---- welcome-back summary
    val lastOpenedEpochMs: Long = 0,
    val sinceLastOpen: Summary = Summary(),
) {
    fun xpOf(skill: Skill): Double = xp[skill] ?: 0.0
    fun levelOf(skill: Skill): Int = XpTable.levelForXp(xpOf(skill))
    fun countOf(itemId: String): Long = inventory[itemId] ?: 0L
    val maxHp: Int get() = levelOf(Skill.HEALTH)
    val currentHp: Double get() = (maxHp - hpMissing).coerceAtLeast(0.0)
    val location: Location get() = GameData.locations.getValue(locationId)
    val isTravelling: Boolean get() = travel != null

    companion object {
        const val SAVE_VERSION = 6

        fun defaultXp(): Map<Skill, Double> = Skill.entries.associateWith {
            if (it == Skill.HEALTH) XpTable.xpForLevel(10).toDouble() else 0.0
        }

        fun newGame(nowEpochMs: Long, startOfTodayEpochMs: Long) = GameState(
            startedAtEpochMs = startOfTodayEpochMs, // today's activity so far counts
            lastSyncEpochMs = nowEpochMs,
            lastOpenedEpochMs = nowEpochMs,
        )
    }
}

@Serializable
data class Travel(
    val fromId: String,
    val toId: String,
    val totalMeters: Double,
    val progressMeters: Double = 0.0,
    /** The location the trip started from (where the player last stood). Redirects are measured from here. */
    val originId: String = fromId,
) {
    /** How far the player currently is from [originId]. */
    val metersFromOrigin: Double get() = if (toId == originId) remainingMeters else progressMeters

    val remainingMeters: Double get() = (totalMeters - progressMeters).coerceAtLeast(0.0)
    val fraction: Float get() = if (totalMeters <= 0) 1f else (progressMeters / totalMeters).toFloat().coerceIn(0f, 1f)
}

/** A queued job. target null = keep going until it can't (inputs run out, or forever for gathering). */
@Serializable
data class Job(
    val activityId: String,
    val target: Long? = null,
    val done: Long = 0,
) {
    val remaining: Long? get() = target?.let { (it - done).coerceAtLeast(0) }
}

@Serializable
enum class DefeatOption(val displayName: String) {
    SWITCH_TO_SKILLING("Switch to skilling"),
    RESPAWN("Respawn in town"),
}

@Serializable
data class Structure(val buildingId: String, val condition: Double = 1.0) {
    val def: BuildingDef get() = GameData.buildings.getValue(buildingId)
    val isRuined: Boolean get() = condition <= 0.0
    val isWeakened: Boolean get() = condition < 0.5
}

@Serializable
data class Home(val townId: String, val structures: List<Structure> = emptyList()) {
    val hasHouse: Boolean get() = structures.any { it.def.kind == BuildingKind.HOUSE }
}

@Serializable
data class Project(
    val buildingId: String,
    /** A location id for facilities, or GameData.HOME for the house and wings. */
    val locationId: String,
    val workTotal: Double,
    val workDone: Double = 0.0,
    val repair: Boolean = false,
) {
    val fraction: Float get() = if (workTotal <= 0) 1f else (workDone / workTotal).toFloat().coerceIn(0f, 1f)
}

/** One action's outcome: what was attempted, whether it worked, and what it produced. */
@Serializable
data class ActionResult(val activityId: String, val ok: Boolean, val items: Map<String, Long> = emptyMap())

@Serializable
data class Buff(val potionId: String, val effortLeft: Double) {
    val effect: PotionEffect? get() = GameData.potions[potionId]
}

@Serializable
data class Move(val fromTownId: String, val toTownId: String, val fee: Long)

@Serializable
data class Fight(val enemyId: String, val enemyHp: Int)

@Serializable
data class GroundStack(
    val locationId: String,
    val itemId: String,
    val quantity: Long,
    val expiresAtEpochMs: Long,
)

@Serializable
data class DayLedger(
    val totalKcal: Double = 0.0,
    val activeKcal: Double = 0.0,
    val distanceM: Double = 0.0,
)

/** Everything that happened since the app was last opened. */
@Serializable
data class Summary(
    val totalKcal: Double = 0.0,
    val activeKcal: Double = 0.0,
    val distanceM: Double = 0.0,
    val arrivals: List<String> = emptyList(),
    val xp: Map<Skill, Double> = emptyMap(),
    /** Latest level reached, for skills that levelled up. */
    val levelsReached: Map<Skill, Int> = emptyMap(),
    val items: Map<String, Long> = emptyMap(),
    /** Subset of items that overflowed onto the ground. */
    val groundItems: Map<String, Long> = emptyMap(),
) {
    fun isEmpty(): Boolean =
        totalKcal <= 0.0 && distanceM <= 0.0 && xp.isEmpty() && items.isEmpty() && arrivals.isEmpty()
}
