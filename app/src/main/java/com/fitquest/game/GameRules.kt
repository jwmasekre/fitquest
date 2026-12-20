package com.fitquest.game

import kotlin.math.floor
import kotlin.math.min

/** What calories will go to next, and why. */
data class Plan(val activity: Activity, val jobIndex: Int?)

/**
 * Read-only rules: requirements, limits and choices. No randomness, no state changes.
 * The UI uses these directly; [GameEngine] uses them to apply changes.
 */
object GameRules {

    // ---------------------------------------------------------------- levels & capacities

    val startingTotalLevel: Int = Skill.entries.size - 1 + 10 // Health starts at 10

    fun totalLevel(s: GameState): Int = Skill.entries.sumOf { s.levelOf(it) }

    fun queueSlots(s: GameState): Int =
        (Balance.BASE_QUEUE_SLOTS + (totalLevel(s) - startingTotalLevel) / Balance.TOTAL_LEVELS_PER_QUEUE_SLOT)
            .coerceIn(Balance.BASE_QUEUE_SLOTS, Balance.MAX_QUEUE_SLOTS)

    fun inventorySlots(s: GameState): Int =
        Balance.BASE_INVENTORY_SLOTS + homeStructures(s).sumOf { st ->
            val slots = st.def.extraSlots
            if (st.isWeakened) slots / 2 else slots
        }

    fun hasRoomFor(s: GameState, itemId: String): Boolean =
        itemId in s.inventory || s.inventory.size < inventorySlots(s)

    fun canUseBank(s: GameState): Boolean = !s.isTravelling && s.location.hasBank

    // ---------------------------------------------------------------- gear & styles

    fun equippedGear(s: GameState, slot: EquipSlot): Equipment? =
        s.equipped[slot]?.let { GameData.equipment[it] }

    fun currentStyle(s: GameState): CombatStyle =
        if (equippedGear(s, EquipSlot.WEAPON)?.ranged == true) s.rangedStyle else s.meleeStyle

    fun trainedSkill(s: GameState, a: Activity): Skill = a.skill ?: currentStyle(s).trains

    /** XP-rate and yield multiplier from the tool or weapon this activity uses. */
    fun gearMultiplier(s: GameState, a: Activity): Double =
        a.toolSlot?.let { equippedGear(s, it)?.multiplier } ?: 1.0

    fun canEquip(s: GameState, itemId: String): Boolean {
        val eq = GameData.equipment[itemId] ?: return false
        return s.countOf(itemId) > 0 && s.levelOf(eq.equipSkill) >= eq.equipLevel
    }

    // ---------------------------------------------------------------- current action progress

    /** Progress toward finishing the current action: a label and 0..1. null when idle. */
    data class ActionProgress(val label: String, val fraction: Float)

    fun currentProgress(s: GameState): ActionProgress? {
        val plan = plan(s) ?: return null
        val a = plan.activity
        return when (a.kind) {
            ActivityKind.GATHER, ActivityKind.PROCESS -> {
                val carry = (s.actionCarry[a.id] ?: 0.0).toFloat()
                val next = a.outputs.firstOrNull()?.let { GameData.itemName(it.itemId) } ?: a.name
                ActionProgress("Next $next: ${(carry * 100).toInt()}%", carry.coerceIn(0f, 1f))
            }
            ActivityKind.COMBAT -> {
                val enemy = GameData.enemies[a.id] ?: return null
                val hp = s.fight?.takeIf { it.enemyId == a.id }?.enemyHp ?: enemy.hp
                ActionProgress("${enemy.name}: $hp/${enemy.hp} HP", 1f - hp.toFloat() / enemy.hp)
            }
            ActivityKind.BUILD -> {
                val f = projectFor(s, a)?.fraction ?: 0f
                ActionProgress("${if (a.repair) "Repaired" else "Built"}: ${(f * 100).toInt()}%", f)
            }
        }
    }

    // ---------------------------------------------------------------- potions

    /** XP multiplier from active potions for this skill's category (1.0 = none). */
    fun xpMultiplier(s: GameState, skill: Skill): Double =
        1.0 + s.buffs.sumOf { it.effect?.xpBoost?.get(skill.category) ?: 0.0 }

    /** Effective-level boost from active potions (used in combat formulas). */
    fun levelBoost(s: GameState, skill: Skill): Double =
        s.buffs.sumOf { it.effect?.levelBoost?.get(skill) ?: 0.0 }

    fun travelMultiplier(s: GameState): Double =
        s.buffs.fold(1.0) { acc, b -> acc * (b.effect?.travelMultiplier ?: 1.0) }

    // ---------------------------------------------------------------- campfire

    fun usesCampfire(s: GameState, a: Activity): Boolean =
        a.kind == ActivityKind.PROCESS && a.station != null && a.station !in stationsHere(s) && a.campfireOk

    /** Campfire actions available from the current fire plus logs in the inventory. */
    fun fuelCapacity(s: GameState): Double =
        s.fuelCarry + Wood.entries.sumOf { s.countOf(it.logId).toDouble() * it.actionsPerLog }

    /** Quality of the station this recipe would use here; null when done by hand or on a campfire. */
    fun stationQuality(s: GameState, a: Activity): Int? = a.station?.let { stationsHere(s)[it] }

    /**
     * Chance an action fails. Production (DESIGN.md 5.7): falls with level over the recipe and with
     * station quality over the recipe tier. Hand recipes are neutral; a campfire counts as a
     * station a couple of tiers too low.
     */
    fun failChance(s: GameState, a: Activity): Double {
        if (a.kind == ActivityKind.GATHER && a.failOutputs.isNotEmpty()) {
            // Gathering spots that can fail (fishing's carp, DESIGN.md 23) never get fully reliable.
            val over = s.levelOf(a.skill ?: return 0.0) - a.levelReq
            return (Balance.GATHER_FAIL_BASE_CHANCE - over * Balance.GATHER_FAIL_DROP_PER_LEVEL)
                .coerceIn(Balance.GATHER_FAIL_MIN_CHANCE, 1.0)
        }
        if (a.kind != ActivityKind.PROCESS) return 0.0
        val skill = a.skill ?: return 0.0
        val over = s.levelOf(skill) - a.levelReq
        val qualityOver = when {
            a.station == null -> 0
            usesCampfire(s, a) -> -Balance.CAMPFIRE_TIER_PENALTY
            else -> (stationQuality(s, a) ?: a.tier) - a.tier
        }
        return (Balance.FAIL_BASE_CHANCE - over * Balance.FAIL_DROP_PER_LEVEL -
            qualityOver * Balance.FAIL_DROP_PER_STATION_TIER).coerceIn(0.0, 1.0)
    }

    // ---------------------------------------------------------------- shops

    fun shopsHere(s: GameState): Map<ShopType, Int> = if (s.isTravelling) emptyMap() else s.location.shops

    /** A shop here that buys this item (every shop pays the same price), or null. */
    fun buyerHere(s: GameState, itemId: String): ShopType? {
        val item = GameData.items[itemId] ?: return null
        return shopsHere(s).keys.firstOrNull { it.buys(item) }
    }

    fun canSell(s: GameState, itemId: String): Boolean = s.countOf(itemId) > 0 && buyerHere(s, itemId) != null

    // ---------------------------------------------------------------- what can be done

    /**
     * The state the moment the current trip ends: at the destination, home moved if this trip is the
     * move. The selection is kept only if it can run there. null when not travelling.
     */
    fun arrivalState(s: GameState): GameState? {
        val t = s.travel ?: return null
        val move = s.move
        val home = s.home
        val moved = if (move != null && home != null && move.toTownId == t.toId) {
            s.copy(home = home.copy(townId = t.toId), move = null)
        } else s
        val arrived = moved.copy(travel = null, locationId = t.toId, discovered = s.discovered + t.toId)
        val keep = arrived.selectedActivityId?.let { GameData.activities[it] }?.let { canRun(arrived, it) } == true
        return if (keep) arrived else arrived.copy(selectedActivityId = null)
    }

    /**
     * Planning ahead (DESIGN.md 12.1): while travelling to a place the player has visited, the World
     * tab shows what's there as of arrival, so jobs and a selection can be set up on the move.
     * null when not travelling or the destination hasn't been visited.
     */
    fun planAheadState(s: GameState): GameState? =
        s.travel?.takeIf { it.toId in s.discovered }?.let { arrivalState(s) }

    /** null when the activity can be done right now; otherwise a short reason why not. */
    fun blocker(s: GameState, a: Activity): String? {
        if (s.isTravelling) return "Travelling"
        if (a.kind == ActivityKind.BUILD) return buildBlocker(s, a)
        when (a.kind) {
            ActivityKind.GATHER, ActivityKind.COMBAT ->
                if (a.id !in s.location.activityIds) return "Not found here"
            ActivityKind.BUILD -> Unit
            ActivityKind.PROCESS -> {
                val station = a.station
                if (station != null && station !in stationsHere(s)) {
                    if (!a.campfireOk) return "Needs a ${station.displayName}"
                    if (fuelCapacity(s) < 1.0) return "Needs logs for a campfire"
                } else if (station != null && (stationsHere(s)[station] ?: 0) < a.tier) {
                    return "Needs a better ${station.displayName}"
                }
            }
        }
        val skill = trainedSkill(s, a)
        if (s.levelOf(skill) < a.levelReq) return "Needs ${skill.displayName} ${a.levelReq}"
        a.toolSlot?.let { slot ->
            val gear = equippedGear(s, slot) ?: return "Needs a ${slot.displayName}"
            if (gear.tier < a.minToolTier) {
                val needed = ToolMaterial.entries.first { it.tier == a.minToolTier }.displayName.lowercase()
                return "Needs a $needed or better ${slot.displayName}"
            }
        }
        a.inputs.forEach { (id, qty) ->
            if (s.countOf(id) < qty) return "Needs ${GameData.itemName(id)}"
        }
        if (a.kind == ActivityKind.COMBAT) {
            if (s.recovering && s.hpMissing > 0.0) return "Recovering after defeat"
            if (equippedGear(s, EquipSlot.WEAPON)?.ranged == true && CombatMath.bestAmmo(s.inventory) == null) {
                return "Needs arrows"
            }
        }
        return null
    }

    fun canRun(s: GameState, a: Activity): Boolean = blocker(s, a) == null

    /** Max whole actions possible before inputs, fuel or the job target run out. */
    fun actionLimit(s: GameState, a: Activity, job: Job?): Long {
        var limit = Long.MAX_VALUE
        a.inputs.forEach { (id, qty) -> limit = min(limit, s.countOf(id) / qty) }
        if (usesCampfire(s, a)) limit = min(limit, floor(fuelCapacity(s)).toLong())
        job?.remaining?.let { limit = min(limit, it) }
        return limit
    }

    /** Activities to show at the current location: resources here plus recipes possible here. */
    fun visibleActivities(s: GameState): List<Activity> {
        val here = s.location
        val gather = here.activityIds.mapNotNull { GameData.activities[it] }
        val process = GameData.activities.values.filter { a ->
            a.kind == ActivityKind.PROCESS && (a.station == null || a.station in stationsHere(s) || a.campfireOk)
        }
        return gather + process.sortedWith(compareBy({ it.skill?.ordinal }, { it.levelReq })) + constructionOptions(s)
    }

    /**
     * Where calories go: first runnable queued job, else the selected activity, else the
     * runnable gathering/combat activity whose skill is lowest.
     */
    fun plan(s: GameState): Plan? {
        if (s.isTravelling) return null
        s.queue.forEachIndexed { i, job ->
            val a = GameData.activities[job.activityId] ?: return@forEachIndexed
            if ((job.remaining ?: 1L) > 0 && canRun(s, a)) return Plan(a, i)
        }
        s.selectedActivityId?.let { id ->
            GameData.activities[id]?.takeIf { canRun(s, it) }?.let { return Plan(it, null) }
        }
        return s.location.activityIds
            .mapNotNull { GameData.activities[it] }
            .filter { canRun(s, it) }
            .minByOrNull { s.xpOf(trainedSkill(s, it)) }
            ?.let { Plan(it, null) }
    }

    // ---------------------------------------------------------------- construction

    fun isHomeTown(s: GameState, locationId: String = s.locationId): Boolean = s.home?.townId == locationId

    /** Home structures that currently work (not ruined). Empty unless the house is built. */
    fun homeStructures(s: GameState): List<Structure> =
        s.home?.takeIf { it.hasHouse }?.structures?.filterNot { it.isRuined } ?: emptyList()

    /** Structures at a place: the home (GameData.HOME) or a location's facilities. */
    fun structuresAt(s: GameState, place: String): List<Structure> =
        if (place == GameData.HOME) s.home?.structures ?: emptyList() else s.facilities[place] ?: emptyList()

    /** Where a building of this kind would go if built from here, or null if nowhere. */
    fun placeFor(s: GameState, def: BuildingDef): String? = when (def.kind) {
        BuildingKind.HOUSE, BuildingKind.WING -> if (isHomeTown(s) && !s.isTravelling) GameData.HOME else null
        BuildingKind.FACILITY -> if (!s.location.isTown && !s.isTravelling) s.locationId else null
    }

    /**
     * Stations available here: the location's own, plus home wings (in the home town) and local
     * facilities. Weakened structures work one quality tier lower; ruined ones not at all.
     */
    fun stationsHere(s: GameState): Map<Station, Int> {
        if (s.isTravelling) return emptyMap()
        val out = s.location.stations.toMutableMap()
        val built = (if (isHomeTown(s)) homeStructures(s) else emptyList()) +
            (s.facilities[s.locationId] ?: emptyList()).filterNot { it.isRuined }
        for (st in built) {
            st.def.stations.forEach { (station, quality) ->
                val q = if (st.isWeakened) quality - 1 else quality
                out[station] = maxOf(out[station] ?: 0, q)
            }
        }
        return out
    }

    fun regenMultiplier(s: GameState): Double {
        if (s.isTravelling || !isHomeTown(s)) return 1.0
        val bonus = homeStructures(s).maxOfOrNull { st ->
            val extra = st.def.regenMultiplier - 1.0
            if (st.isWeakened) extra / 2 else extra
        } ?: 0.0
        return 1.0 + bonus
    }

    fun respawnLocation(s: GameState): String =
        s.home?.takeIf { it.hasHouse }?.townId ?: GameData.START_LOCATION_ID

    fun footprintMultiplier(s: GameState): Double {
        val level = s.levelOf(Skill.CONSTRUCTION)
        return Balance.FOOTPRINT_STEPS.first { level >= it.first }.second
    }

    fun footprint(s: GameState, def: BuildingDef): Int = kotlin.math.ceil(def.size * footprintMultiplier(s)).toInt()

    fun capacityAt(s: GameState, place: String): Int =
        if (place == GameData.HOME) s.home?.let { GameData.locations.getValue(it.townId).lotUnits } ?: 0
        else GameData.locations[place]?.buildUnits ?: 0

    fun usedUnits(s: GameState, place: String, excludingGroup: String? = null): Int =
        structuresAt(s, place).filter { it.def.group != excludingGroup }.sumOf { footprint(s, it.def) }

    fun lotPrice(townId: String): Long {
        val km = GameData.pathMeters(GameData.START_LOCATION_ID, townId) / 1000.0
        return Balance.LOT_BASE_PRICE + (Balance.LOT_PRICE_PER_KM * km).toLong()
    }

    fun teardownReturn(s: GameState): Double =
        (Balance.TEARDOWN_RETURN_BASE + Balance.TEARDOWN_RETURN_PER_LEVEL * s.levelOf(Skill.CONSTRUCTION))
            .coerceAtMost(Balance.TEARDOWN_RETURN_MAX)

    fun repairMaterials(def: BuildingDef): Map<String, Int> =
        def.materials.mapValues { (_, qty) -> kotlin.math.ceil(qty * Balance.REPAIR_FRACTION).toInt() }

    fun projectFor(s: GameState, a: Activity): Project? {
        val def = a.buildingId?.let { GameData.buildings[it] } ?: return null
        val place = placeFor(s, def) ?: return null
        return s.projects.firstOrNull { it.buildingId == def.id && it.locationId == place && it.repair == a.repair }
    }

    fun buildBlocker(s: GameState, a: Activity): String? {
        if (s.move != null) return "Moving house"
        val def = a.buildingId?.let { GameData.buildings[it] } ?: return "Unknown building"
        val place = placeFor(s, def) ?: return when (def.kind) {
            BuildingKind.FACILITY -> "Facilities are built outside towns"
            else -> if (s.home == null) "Buy a home lot first" else "Your home is in ${GameData.locations[s.home.townId]?.name}"
        }
        val here = structuresAt(s, place)
        if (a.repair) {
            val st = here.firstOrNull { it.buildingId == def.id } ?: return "Not built"
            if (projectFor(s, a) != null) return null
            if (st.condition >= 1.0) return "In good repair"
            repairMaterials(def).forEach { (id, qty) -> if (s.countOf(id) < qty) return "Needs $qty ${GameData.itemName(id)}" }
            return null
        }
        if (def.kind == BuildingKind.HOUSE && s.home?.hasHouse == true) return "Already built"
        if (def.kind == BuildingKind.WING && s.home?.hasHouse != true) return "Build the house first"
        if (s.levelOf(Skill.CONSTRUCTION) < def.levelReq) return "Needs Construction ${def.levelReq}"
        if (projectFor(s, a) != null) return null // already started: just keep working
        if (here.any { it.buildingId == def.id }) return "Already built"
        if (usedUnits(s, place, def.group) + footprint(s, def) > capacityAt(s, place)) return "Not enough space"
        def.materials.forEach { (id, qty) -> if (s.countOf(id) < qty) return "Needs $qty ${GameData.itemName(id)}" }
        return null
    }

    /**
     * Build and repair options worth showing here: for each group, the next tier up (or tier 1)
     * plus repairs of anything damaged, plus projects already under way.
     */
    fun constructionOptions(s: GameState): List<Activity> {
        if (s.isTravelling) return emptyList()
        val defs = GameData.buildings.values.filter { placeFor(s, it) != null }
        if (defs.isEmpty()) return emptyList()
        val place = placeFor(s, defs.first()) ?: return emptyList()
        val built = structuresAt(s, place)
        val builtTier = built.associate { it.def.group to it.def.tier }
        val next = defs.groupBy { it.group }.mapNotNull { (group, tiers) ->
            val have = builtTier[group] ?: -1
            tiers.filter { it.tier > have }.minByOrNull { it.tier }
        }
        val inProgress = s.projects.filter { it.locationId == place && !it.repair }.mapNotNull { GameData.buildings[it.buildingId] }
        val builds = (next + inProgress).distinct().map { GameData.activities.getValue("build_${it.id}") }
        val repairs = built.filter { it.condition < 1.0 }.map { GameData.activities.getValue("repair_${it.buildingId}") }
        return (builds + repairs).sortedBy { a -> a.buildingId?.let { GameData.buildings[it]?.levelReq } ?: 0 }
    }

    /** Why the player can't start moving home to this town, or null. */
    fun moveBlocker(s: GameState, toTownId: String): String? {
        val home = s.home ?: return "You don't have a home"
        val town = GameData.locations[toTownId] ?: return "Unknown town"
        if (!town.isTown) return "Homes are in towns"
        if (s.move != null) return "Already moving"
        if (s.isTravelling || s.locationId != home.townId) return "Start the move from your current home"
        if (toTownId == home.townId) return "That's your home already"
        val needed = home.structures.sumOf { footprint(s, it.def) }
        if (needed > town.lotUnits) return "Lot too small: tear down ${needed - town.lotUnits} units first"
        if (s.coins < lotPrice(toTownId)) return "Needs ${lotPrice(toTownId)} coins"
        return null
    }

    fun lotBlocker(s: GameState): String? {
        if (s.home != null) return "You already have a home"
        if (s.isTravelling || !s.location.isTown) return "Lots are sold in towns"
        if (s.coins < lotPrice(s.locationId)) return "Needs ${lotPrice(s.locationId)} coins"
        return null
    }

    // ---------------------------------------------------------------- travel on the route graph

    /** Longest route the player's Agility allows, in road-hex equivalents. */
    fun maxRouteCost(s: GameState): Double = Balance.maxRouteCost(s.levelOf(Skill.AGILITY))

    /** Lowest Agility level that allows a route this hard. */
    fun agilityNeeded(cost: Double): Int = (1..XpTable.MAX_LEVEL).first { Balance.maxRouteCost(it) >= cost - 1e-9 }

    fun routeAllowed(s: GameState, r: RouteDef): Boolean = r.cost <= maxRouteCost(s) + 1e-9

    /** Route length in meters, times the developer travel scale (1.0 outside testing). */
    fun routeMeters(s: GameState, r: RouteDef): Double = r.meters * s.devTravelScale

    /** Kept for callers that want the meters between two connected places. */
    fun travelMeters(s: GameState, fromId: String, toId: String): Double =
        GameData.route(fromId, toId)?.let { routeMeters(s, it) } ?: GameData.pathMeters(fromId, toId) * s.devTravelScale

    data class TravelOption(
        val locationId: String,
        /** Meters left to walk if picked now. */
        val meters: Double,
        val route: RouteDef?,
        /** Why it can't be picked, or null. */
        val blocker: String?,
        val isCurrentDestination: Boolean = false,
    )

    /**
     * Where the player can head: routes from where they stand, or mid-trip, routes from the trip's
     * starting point (walking already done counts toward the new route) plus turning back.
     */
    fun travelOptions(s: GameState): List<TravelOption> {
        if (s.move != null) {
            val t = s.travel ?: return emptyList()
            return listOf(TravelOption(t.toId, t.remainingMeters, null, null, isCurrentDestination = true))
        }
        val t = s.travel
        val origin = t?.originId ?: s.locationId
        val away = t?.metersFromOrigin ?: 0.0
        val out = mutableListOf<TravelOption>()
        if (t != null) {
            out += if (t.toId == origin) {
                TravelOption(origin, t.remainingMeters, null, null, isCurrentDestination = true) // already heading back
            } else {
                TravelOption(origin, away, GameData.route(origin, t.toId), null) // turn back
            }
        }
        for (r in GameData.neighbors[origin].orEmpty().sortedBy { it.cost }) {
            val dest = r.other(origin)
            val current = t?.toId == dest
            val meters = if (current) t!!.remainingMeters else (routeMeters(s, r) - away).coerceAtLeast(0.0)
            val blocker = if (routeAllowed(s, r)) null else "Needs Agility ${agilityNeeded(r.cost)}"
            out += TravelOption(dest, meters, r, blocker, isCurrentDestination = current)
        }
        return out
    }

    /** Meters still to walk if the player picks this destination now (mirrors GameEngine.startTravel). */
    fun distanceTo(s: GameState, destinationId: String): Double =
        travelOptions(s).firstOrNull { it.locationId == destinationId }?.meters
            ?: if (destinationId == s.locationId && !s.isTravelling) 0.0 else GameData.pathMeters(s.locationId, destinationId)

    // ---------------------------------------------------------------- discovery & atlas

    fun isDiscovered(s: GameState, id: String): Boolean = id in s.discovered

    /** Neighbors of discovered places that haven't been visited yet. */
    fun knownLocations(s: GameState): Set<String> =
        s.discovered.flatMap { d -> GameData.neighbors[d].orEmpty().map { it.other(d) } }.toSet() - s.discovered

    fun amenities(loc: Location): List<String> = buildList {
        if (loc.hasBank) add("Bank")
        if (loc.isTown) add("Home lots")
        loc.shops.forEach { (shop, tier) -> add("${shop.displayName} (tier $tier)") }
        loc.stations.forEach { (st, q) -> add("${st.displayName.replaceFirstChar { it.uppercase() }} (quality $q)") }
    }

    fun resources(loc: Location): List<String> = loc.activityIds.mapNotNull { id ->
        val a = GameData.activities[id] ?: return@mapNotNull null
        val enemy = GameData.enemies[id]
        if (enemy != null) "${a.name} (level ${enemy.combatLevel})" else "${a.name} (${a.skill?.displayName} ${a.levelReq})"
    }

    data class AtlasEntry(
        val locationId: String,
        val discovered: Boolean,
        /** Stops from where the player is, inclusive; undiscovered stops are flagged by the UI. */
        val path: List<String>?,
        val meters: Double?,
        val amenities: List<String>,
        val resources: List<String>,
    )

    /**
     * Every discovered or known location, nearest first, with its route from where the player is.
     * Routes respect the Agility limit. With devAtlasShowUnknown off, routes only pass through
     * discovered places. [query] matches names, and for discovered places, amenities and resources.
     */
    fun atlas(s: GameState, query: String = ""): List<AtlasEntry> {
        val here = s.travel?.originId ?: s.locationId
        val q = query.trim().lowercase()
        val entries = (s.discovered + knownLocations(s)).mapNotNull { id ->
            val loc = GameData.locations[id] ?: return@mapNotNull null
            val discovered = id in s.discovered
            val amen = if (discovered) amenities(loc) else emptyList()
            val res = if (discovered) resources(loc) else emptyList()
            if (q.isNotEmpty() && (listOf(loc.name) + amen + res).none { it.lowercase().contains(q) }) return@mapNotNull null
            val path = GameData.shortestPath(
                here, id,
                routeOk = { routeAllowed(s, it) },
                viaOk = { s.devAtlasShowUnknown || it in s.discovered },
            )
            AtlasEntry(
                id, discovered, path?.first, path?.second?.let { it * Balance.METERS_PER_ROAD_HEX * s.devTravelScale },
                amen, res,
            )
        }
        return entries.sortedWith(compareBy({ it.meters ?: Double.MAX_VALUE }, { GameData.locations[it.locationId]?.name }))
    }
}
