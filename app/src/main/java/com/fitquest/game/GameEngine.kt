package com.fitquest.game

import kotlin.math.floor
import kotlin.math.min
import kotlin.random.Random

data class EngineResult(val state: GameState, val events: List<GameEvent>)

/**
 * Applies game rules to state. Pure apart from [rng] (cooking burns, drops, tool perks):
 * pass a seeded Random in tests.
 */
class GameEngine(private val rng: Random = Random.Default) {
    private val combat = CombatSim(rng)

    // ============================================================== energy (calories + distance)

    /**
     * Credit a chunk of real-world activity.
     *
     * While travelling: distance advances the trip and calories train Agility. If the trip finishes
     * partway through this chunk, calories are split in proportion to the distance used, and the
     * remainder goes to activities at the destination.
     */
    fun applyEnergy(
        state: GameState,
        totalKcal: Double,
        activeKcal: Double,
        distanceM: Double,
        nowMs: Long,
    ): EngineResult {
        val active = activeKcal.coerceAtLeast(0.0)
        val resting = (totalKcal - active).coerceAtLeast(0.0)
        val realDist = distanceM.coerceAtLeast(0.0)
        val dist = realDist * GameRules.travelMultiplier(state) // stride potions stretch each step
        val events = mutableListOf<GameEvent>()

        var s = pruneGround(state, nowMs)
        s = s.copy(
            sinceLastOpen = s.sinceLastOpen.copy(
                totalKcal = s.sinceLastOpen.totalKcal + resting + active,
                activeKcal = s.sinceLastOpen.activeKcal + active,
                distanceM = s.sinceLastOpen.distanceM + realDist,
            )
        )

        s = wearStructures(s, active + resting / Balance.ACTIVE_MULTIPLIER, events)

        val baseXp = Balance.xpFromEnergy(resting, active)
        if (baseXp <= 0.0 && dist <= 0.0) return EngineResult(s, events)

        var budget = baseXp
        val travel = s.travel
        if (travel != null) {
            val travelShare = if (dist > travel.remainingMeters && dist > 0.0) travel.remainingMeters / dist else 1.0
            s = addXp(s, Skill.AGILITY, baseXp * travelShare * GameRules.xpMultiplier(s, Skill.AGILITY), events)
            s = heal(s, baseXp * travelShare * Balance.COMBAT_SECONDS_PER_XP)
            budget = baseXp * (1.0 - travelShare)
            s = advanceTravel(s, dist, events)
        }

        if (!s.isTravelling && budget > 0.0) s = spend(s, budget, nowMs, events)
        s = wearOffBuffs(s, active + resting / Balance.ACTIVE_MULTIPLIER, events) // after: the effects applied to this chunk
        return progressQuests(s, events, nowMs)
    }

    /** Logged stationary cardio converted to travel distance. Only valid while travelling. */
    fun applyCardioToTravel(state: GameState, sessionId: String, meters: Double): EngineResult {
        if (!state.isTravelling || sessionId in state.appliedSessionIds) return EngineResult(state, emptyList())
        val events = mutableListOf<GameEvent>()
        val s = advanceTravel(state, meters, events)
        return EngineResult(s.copy(appliedSessionIds = s.appliedSessionIds + sessionId), events)
    }

    // ============================================================== player choices

    /**
     * Travel along a route. From a standstill: any route from here that Agility allows. Mid-trip:
     * turn back to the starting point, or switch to another route from the starting point; the
     * distance already walked counts toward it (arriving at once if it already covers it).
     */
    fun startTravel(state: GameState, destinationId: String): GameState {
        if (destinationId !in GameData.locations) return state
        if (state.move != null) return state // locked trip: cancel the move first
        val option = GameRules.travelOptions(state).firstOrNull { it.locationId == destinationId } ?: return state
        if (option.blocker != null || option.isCurrentDestination) return state
        val t = state.travel
        if (t == null) {
            val route = option.route ?: return state
            return state.copy(
                travel = Travel(state.locationId, destinationId, GameRules.routeMeters(state, route), originId = state.locationId),
                selectedActivityId = null,
            )
        }
        val away = t.metersFromOrigin
        if (destinationId == t.originId) { // turn back: the way home is as long as the way out so far
            return state.copy(travel = Travel(t.toId, t.originId, away, 0.0, originId = t.originId))
        }
        val route = option.route ?: return state
        val meters = GameRules.routeMeters(state, route)
        val redirected = state.copy(travel = Travel(t.originId, destinationId, meters, 0.0, originId = t.originId))
        // Walking already done counts toward the new route.
        return if (away >= meters) advanceTravel(redirected, meters, mutableListOf())
        else redirected.copy(travel = redirected.travel?.copy(progressMeters = away))
    }

    fun selectActivity(state: GameState, activityId: String?): GameState {
        if (activityId == null) return state.copy(selectedActivityId = null)
        val a = GameData.activities[activityId] ?: return state
        // While travelling to a visited place, pick what to do on arrival (DESIGN.md 12.1).
        val judgeBy = if (state.isTravelling) GameRules.planAheadState(state) ?: return state else state
        return if (GameRules.canRun(judgeBy, a)) state.copy(selectedActivityId = activityId) else state
    }

    fun setCombatStyle(state: GameState, style: CombatStyle): GameState =
        if (style.ranged) state.copy(rangedStyle = style) else state.copy(meleeStyle = style)

    /** Developer option: shrink or restore travel distances. Rescales a trip in progress too. */
    fun setDevTravelScale(state: GameState, scale: Double): GameState {
        if (scale <= 0.0) return state
        val ratio = scale / state.devTravelScale
        return state.copy(
            devTravelScale = scale,
            travel = state.travel?.let { it.copy(totalMeters = it.totalMeters * ratio, progressMeters = it.progressMeters * ratio) },
        )
    }

    fun setDevAtlasShowUnknown(state: GameState, show: Boolean): GameState = state.copy(devAtlasShowUnknown = show)

    fun setActionButtons(state: GameState, on: Boolean): GameState = state.copy(actionButtons = on)

    fun setDefeatOption(state: GameState, option: DefeatOption): GameState = state.copy(defeatOption = option)

    fun setAutoEatThreshold(state: GameState, fraction: Double): GameState =
        state.copy(autoEatThreshold = fraction.coerceIn(0.0, 0.95))

    fun equip(state: GameState, itemId: String, nowMs: Long): GameState {
        if (!GameRules.canEquip(state, itemId)) return state
        val gear = GameData.equipment.getValue(itemId)
        var s = state.copy(inventory = removeItems(state.inventory, mapOf(itemId to 1L)))
        val previous = s.equipped[gear.slot]
        s = s.copy(equipped = s.equipped + (gear.slot to itemId))
        if (previous != null) s = addItems(s, mapOf(previous to 1L), nowMs, mutableListOf())
        return s
    }

    // ---- queue

    fun enqueue(state: GameState, activityId: String, target: Long?): GameState {
        if (activityId !in GameData.activities) return state
        if (state.queue.size >= GameRules.queueSlots(state)) return state
        if (target != null && target <= 0) return state
        return state.copy(queue = state.queue + Job(activityId, target))
    }

    fun removeJob(state: GameState, index: Int): GameState =
        if (index !in state.queue.indices) state
        else state.copy(queue = state.queue.filterIndexed { i, _ -> i != index })

    /** Change a queued job's target. null = until it can't. Never below what's already done + 1. */
    fun setJobTarget(state: GameState, index: Int, target: Long?): GameState {
        val job = state.queue.getOrNull(index) ?: return state
        val t = target?.coerceAtLeast(job.done + 1)
        return state.copy(queue = state.queue.mapIndexed { i, j -> if (i == index) j.copy(target = t) else j })
    }

    fun moveJobUp(state: GameState, index: Int): GameState {
        if (index !in 1..state.queue.lastIndex) return state
        val q = state.queue.toMutableList()
        q[index - 1] = q[index].also { q[index] = q[index - 1] }
        return state.copy(queue = q)
    }

    // ---- bank & ground

    fun deposit(state: GameState, itemId: String, quantity: Long? = null): GameState {
        if (!GameRules.canUseBank(state)) return state
        val qty = min(quantity ?: Long.MAX_VALUE, state.countOf(itemId))
        if (qty <= 0) return state
        return state.copy(
            inventory = removeItems(state.inventory, mapOf(itemId to qty)),
            bank = addTo(state.bank, itemId, qty),
        )
    }

    fun depositAll(state: GameState): GameState =
        state.inventory.keys.fold(state) { s, id -> deposit(s, id) }

    fun withdraw(state: GameState, itemId: String, quantity: Long? = null): GameState {
        if (!GameRules.canUseBank(state) || !GameRules.hasRoomFor(state, itemId)) return state
        val qty = min(quantity ?: Long.MAX_VALUE, state.bank[itemId] ?: 0L)
        if (qty <= 0) return state
        return state.copy(
            bank = removeItems(state.bank, mapOf(itemId to qty)),
            inventory = addTo(state.inventory, itemId, qty),
        )
    }

    /**
     * Drop items from the inventory onto the ground here (frees the slot). They stay for 24 hours
     * like any overflow and can be picked back up. null quantity = the whole stack.
     */
    fun dropItem(state: GameState, itemId: String, quantity: Long? = null, nowMs: Long): GameState {
        if (state.isTravelling) return state
        val qty = min(quantity ?: Long.MAX_VALUE, state.countOf(itemId))
        if (qty <= 0) return state
        return state.copy(
            inventory = removeItems(state.inventory, mapOf(itemId to qty)),
            ground = dropOnGround(state.ground, state.locationId, itemId, qty, nowMs),
        )
    }

    /** Pick up everything on the ground here that fits in the inventory. */
    fun pickUpGround(state: GameState, nowMs: Long): GameState {
        var s = pruneGround(state, nowMs)
        if (s.isTravelling) return s
        val kept = mutableListOf<GroundStack>()
        for (stack in s.ground) {
            if (stack.locationId == s.locationId && GameRules.hasRoomFor(s, stack.itemId)) {
                s = s.copy(inventory = addTo(s.inventory, stack.itemId, stack.quantity))
            } else {
                kept += stack
            }
        }
        return s.copy(ground = kept)
    }

    // ---- shops

    /** Buy from a shop here. Needs the coins and a free slot (or an existing stack). */
    fun buy(state: GameState, shop: ShopType, itemId: String, quantity: Long): GameState {
        val tier = GameRules.shopsHere(state)[shop] ?: return state
        val item = GameData.items[itemId] ?: return state
        if (quantity <= 0 || item !in GameData.shopStock(shop, tier)) return state
        if (!GameRules.hasRoomFor(state, itemId)) return state
        val cost = item.value.toLong() * quantity
        if (cost > state.coins) return state
        return state.copy(coins = state.coins - cost, inventory = addTo(state.inventory, itemId, quantity))
    }

    /** Sell from the inventory to any shop here that buys the item. null quantity = all. */
    fun sell(state: GameState, itemId: String, quantity: Long? = null): GameState {
        if (GameRules.buyerHere(state, itemId) == null) return state
        val item = GameData.items[itemId] ?: return state
        val qty = min(quantity ?: Long.MAX_VALUE, state.countOf(itemId))
        if (qty <= 0) return state
        return state.copy(
            inventory = removeItems(state.inventory, mapOf(itemId to qty)),
            coins = state.coins + GameData.sellPrice(item) * qty,
        )
    }

    // ---- construction: home lot, moving, teardown

    fun buyLot(state: GameState): GameState {
        if (GameRules.lotBlocker(state) != null) return state
        return state.copy(
            coins = state.coins - GameRules.lotPrice(state.locationId),
            home = Home(state.locationId),
        )
    }

    /** Pay the fee and set off on the locked trip from the current home to the new town. */
    fun startMove(state: GameState, toTownId: String): GameState {
        if (GameRules.moveBlocker(state, toTownId) != null) return state
        val home = state.home ?: return state
        val fee = GameRules.lotPrice(toTownId)
        return state.copy(
            coins = state.coins - fee,
            move = Move(home.townId, toTownId, fee),
            travel = Travel(home.townId, toTownId, GameData.pathMeters(home.townId, toTownId) * state.devTravelScale),
            selectedActivityId = null,
        )
    }

    /** Full refund; the home stays put. The player still has to finish travelling somewhere. */
    fun cancelMove(state: GameState): GameState {
        val move = state.move ?: return state
        return state.copy(coins = state.coins + move.fee, move = null)
    }

    /** Tear down a structure here (home wing in the home town, or a facility in the wild). */
    fun demolish(state: GameState, buildingId: String, nowMs: Long): GameState {
        val def = GameData.buildings[buildingId] ?: return state
        if (state.move != null) return state
        val place = GameRules.placeFor(state, def) ?: return state
        if (GameRules.structuresAt(state, place).none { it.buildingId == buildingId }) return state
        if (def.kind == BuildingKind.HOUSE && GameRules.structuresAt(state, place).size > 1) return state // wings first
        return tearDown(state, place, def.group, nowMs, mutableListOf())
    }

    // ---- developer tools

    /**
     * Debug builds: finish the current thing right now, as if just enough calories were burned.
     * One gather/craft action (failure chance included), one kill, the rest of a build, or the
     * rest of a trip. XP is awarded as normal for the work done.
     */
    fun devFinishCurrent(state: GameState, nowMs: Long): EngineResult {
        val events = mutableListOf<GameEvent>()
        var s = state
        val travel = s.travel
        if (travel != null) {
            s = advanceTravel(s, travel.remainingMeters + 1e-6, events)
            return progressQuests(s, events, nowMs)
        }
        val plan = GameRules.plan(s) ?: return EngineResult(s, events)
        val a = plan.activity
        s = when (a.kind) {
            ActivityKind.GATHER, ActivityKind.PROCESS -> {
                val carry = s.actionCarry[a.id] ?: 0.0
                val budget = (1.0 - carry) * a.xpPerAction / GameRules.gearMultiplier(s, a) + 1e-6
                spend(s, budget, nowMs, events)
            }
            ActivityKind.COMBAT -> {
                val job = plan.jobIndex?.let { s.queue[it] }
                fight(s, a, job, plan.jobIndex, budget = 100_000.0, nowMs, events, killLimit = 1).state
            }
            ActivityKind.BUILD -> {
                val def = GameData.buildings.getValue(a.buildingId!!)
                val remaining = GameRules.projectFor(s, a)?.let { it.workTotal - it.workDone }
                    ?: if (a.repair) def.workXp * Balance.REPAIR_FRACTION else def.workXp
                spend(s, remaining + 1e-6, nowMs, events)
            }
        }
        return progressQuests(s, events, nowMs)
    }

    private fun logResults(s: GameState, results: List<ActionResult>): GameState =
        if (results.isEmpty()) s else s.copy(recentResults = (s.recentResults + results).takeLast(Balance.RESULT_LOG_SIZE))

    // ---- potions

    /** Drink a potion from the inventory. Same group refreshes; different groups stack. */
    fun drink(state: GameState, itemId: String): GameState {
        val effect = GameData.potions[itemId] ?: return state
        if (state.countOf(itemId) <= 0) return state
        val others = state.buffs.filterNot { it.effect?.group == effect.group }
        return state.copy(
            inventory = removeItems(state.inventory, mapOf(itemId to 1L)),
            buffs = others + Buff(itemId, effect.durationEffort),
        )
    }

    private fun wearOffBuffs(s: GameState, effort: Double, events: MutableList<GameEvent>): GameState {
        if (s.buffs.isEmpty() || effort <= 0.0) return s
        val (left, gone) = s.buffs.map { it.copy(effortLeft = it.effortLeft - effort) }.partition { it.effortLeft > 0.0 }
        gone.forEach { events += GameEvent.BuffExpired(it.potionId) }
        return s.copy(buffs = left)
    }

    // ---- quests

    /**
     * Count these events toward the active quest step, then complete as many steps as are now met
     * (state-based steps can already be true). Completing a quest grants its reward and starts the next.
     * Returns the incoming events plus any QuestComplete events. Call after syncs and player actions.
     */
    fun progressQuests(state: GameState, incoming: List<GameEvent>, nowMs: Long): EngineResult {
        val events = incoming.toMutableList()
        var s = state
        var fresh = incoming // events only count toward the step that was active when they happened
        repeat(16) {
            val qs = s.quest ?: return EngineResult(s, events)
            val quest = Quests.all[qs.questId] ?: return EngineResult(s.copy(quest = null), events)
            val step = quest.steps.getOrNull(qs.stepIndex) ?: return EngineResult(s.copy(quest = null), events)
            val counters = Quests.tally(step.condition, qs.counters, fresh)
            fresh = emptyList()
            if (!Quests.isMet(s, step.condition, counters)) {
                return EngineResult(s.copy(quest = qs.copy(counters = counters)), events)
            }
            if (qs.stepIndex + 1 < quest.steps.size) {
                s = s.copy(quest = QuestState(quest.id, qs.stepIndex + 1))
            } else {
                s = s.copy(quest = quest.next?.let { QuestState(it) }, completedQuests = s.completedQuests + quest.id)
                s = s.copy(coins = s.coins + quest.reward.coins)
                quest.reward.xp.forEach { (skill, xp) -> s = addXp(s, skill, xp, events) }
                s = addItems(s, quest.reward.items, nowMs, events)
                events += GameEvent.QuestComplete(quest.id)
            }
        }
        return EngineResult(s, events)
    }

    // ---- welcome back

    /**
     * Call when the app comes to the foreground (after syncing). Returns the summary to show,
     * if the player has been away long enough and anything happened, and resets the accumulator.
     */
    fun openApp(state: GameState, nowMs: Long): Pair<GameState, Summary?> {
        val awayLongEnough = nowMs - state.lastOpenedEpochMs >= Balance.WELCOME_BACK_AFTER_MS
        val summary = state.sinceLastOpen.takeIf { awayLongEnough && !it.isEmpty() }
        return state.copy(lastOpenedEpochMs = nowMs, sinceLastOpen = Summary()) to summary
    }

    // ============================================================== spending calories on activities

    /**
     * Spend an XP budget on the current plan (queue → selection → auto). When a job finishes or
     * runs out of inputs, the rest of the budget flows to the next plan.
     */
    private fun spend(state: GameState, budget0: Double, nowMs: Long, events: MutableList<GameEvent>): GameState {
        var s = state
        var budget = budget0
        var guard = 0
        while (budget > 1e-9 && guard++ < 64) {
            val plan = GameRules.plan(s) ?: break
            val a = plan.activity
            val job = plan.jobIndex?.let { s.queue[it] }

            if (a.kind == ActivityKind.BUILD) {
                val (next, used, finished) = construct(s, a, plan.jobIndex, budget, nowMs, events)
                s = next
                budget -= used
                if (!finished) break
                continue
            }

            if (a.kind == ActivityKind.COMBAT) {
                val (next, used, finished) = fight(s, a, job, plan.jobIndex, budget, nowMs, events)
                s = next
                budget -= used
                if (!finished) break // budget fully used fighting
                continue
            }

            val mult = GameRules.gearMultiplier(s, a)
            val limit = GameRules.actionLimit(s, a, job)
            if (limit <= 0) break // shouldn't happen: plan() only returns runnable activities

            val carry = s.actionCarry[a.id] ?: 0.0
            val progress = carry + budget * mult / a.xpPerAction
            val whole = floor(progress).toLong()

            val done: Long
            val used: Double
            val newCarry: Double
            if (whole >= limit) {
                done = limit
                used = ((limit - carry) * a.xpPerAction / mult).coerceIn(0.0, budget)
                newCarry = 0.0
            } else {
                done = whole
                used = budget
                newCarry = progress - whole
            }
            budget -= used

            val skill = GameRules.trainedSkill(s, a)
            s = addXp(s, skill, used * mult * GameRules.xpMultiplier(s, skill), events)
            s = heal(s, used * Balance.COMBAT_SECONDS_PER_XP)
            s = s.copy(actionCarry = s.actionCarry + (a.id to newCarry))
            if (done > 0) s = performActions(s, a, done, nowMs, events)
            if (plan.jobIndex != null) s = advanceJob(s, plan.jobIndex, done, events)
            if (whole < limit) break // budget fully used on this activity
        }
        return s
    }

    private data class SpendOutcome(val state: GameState, val usedBudget: Double, val finished: Boolean)

    /**
     * Spend budget fighting. XP follows the budget exactly like any other skill (so 1,000 active kcal
     * still means level 15 at base gear); the simulation decides kills, drops, damage taken, food,
     * arrows and whether you survive. Returns finished = true when the fight ended early (job done,
     * defeat, out of arrows) so leftover budget can flow on.
     */
    private fun fight(
        state: GameState,
        a: Activity,
        job: Job?,
        jobIndex: Int?,
        budget: Double,
        nowMs: Long,
        events: MutableList<GameEvent>,
        killLimit: Long = Long.MAX_VALUE,
    ): SpendOutcome {
        val enemy = GameData.enemies.getValue(a.id)
        val offered = budget * Balance.COMBAT_SECONDS_PER_XP
        val r = combat.run(state, enemy, offered, minOf(job?.remaining ?: Long.MAX_VALUE, killLimit))
        val used = (r.seconds / Balance.COMBAT_SECONDS_PER_XP).coerceIn(0.0, budget)

        var s = state.copy(
            inventory = removeItems(state.inventory, r.foodEaten + r.arrowsBroken),
            hpMissing = r.hpMissing,
            fight = r.fight,
        )
        val skill = GameRules.trainedSkill(s, a)
        s = addXp(s, skill, used * GameRules.gearMultiplier(s, a) * GameRules.xpMultiplier(s, skill), events)
        s = addXp(s, Skill.HEALTH, r.damageTaken * Balance.HEALTH_PER_DAMAGE_TAKEN, events, cascade = false)
        if (r.kills > 0) events += GameEvent.Kills(enemy.id, r.kills)
        s = logResults(
            s,
            // Drops aren't tracked per kill; a single kill (e.g. the dev action) shows its drops.
            List(minOf(r.kills, Balance.RESULT_LOG_SIZE.toLong()).toInt()) {
                ActionResult(enemy.id, true, if (r.kills == 1L) r.drops else emptyMap())
            } +
                if (r.defeated) listOf(ActionResult(enemy.id, false)) else emptyList(),
        )
        s = addItems(s, r.drops, nowMs, events)
        if (jobIndex != null) s = advanceJob(s, jobIndex, r.kills, events)
        if (r.defeated) s = defeat(s, enemy, events)

        val endedEarly = r.defeated || r.outOfArrows || r.seconds < offered - 1e-6
        return SpendOutcome(s, used, finished = endedEarly && used > 0.0)
    }

    private fun defeat(state: GameState, enemy: Enemy, events: MutableList<GameEvent>): GameState =
        when (state.defeatOption) {
            DefeatOption.RESPAWN -> {
                val respawn = GameRules.respawnLocation(state)
                events += GameEvent.Defeated(enemy.id, respawn)
                state.copy(
                    locationId = respawn,
                    travel = null,
                    hpMissing = 0.0,
                    fight = null,
                    selectedActivityId = null,
                )
            }
            DefeatOption.SWITCH_TO_SKILLING -> {
                events += GameEvent.Defeated(enemy.id, null)
                state.copy(
                    recovering = true,
                    fight = null,
                    selectedActivityId = state.selectedActivityId.takeUnless { it == enemy.id },
                )
            }
        }

    /** Regenerate HP over the given in-game seconds. */
    private fun heal(s: GameState, seconds: Double): GameState {
        if (s.hpMissing <= 0.0 || seconds <= 0.0) return s
        val rate = CombatMath.regenPerSecond(s.maxHp) * GameRules.regenMultiplier(s)
        val missing = (s.hpMissing - seconds * rate).coerceAtLeast(0.0)
        return s.copy(hpMissing = missing, recovering = s.recovering && missing > 0.0)
    }

    /**
     * Work on a build or repair. The first time, materials are consumed (and anything it replaces
     * is torn down for partial materials back). Work is measured in Construction XP.
     */
    private fun construct(
        state: GameState,
        a: Activity,
        jobIndex: Int?,
        budget: Double,
        nowMs: Long,
        events: MutableList<GameEvent>,
    ): SpendOutcome {
        val def = GameData.buildings.getValue(a.buildingId!!)
        val place = GameRules.placeFor(state, def) ?: return SpendOutcome(state, 0.0, finished = false)
        var s = state
        val project: Project = GameRules.projectFor(s, a) ?: run {
            val materials = if (a.repair) GameRules.repairMaterials(def) else def.materials
            s = s.copy(inventory = removeItems(s.inventory, materials.mapValues { it.value.toLong() }))
            if (!a.repair) s = tearDown(s, place, def.group, nowMs, events)
            val started = Project(
                def.id, place,
                workTotal = if (a.repair) def.workXp * Balance.REPAIR_FRACTION else def.workXp,
                repair = a.repair,
            )
            s = s.copy(projects = s.projects + started)
            started
        }
        val remaining = project.workTotal - project.workDone
        val used = min(budget, remaining)
        s = addXp(s, Skill.CONSTRUCTION, used * GameRules.xpMultiplier(s, Skill.CONSTRUCTION), events)
        s = heal(s, used * Balance.COMBAT_SECONDS_PER_XP)
        val others = s.projects.filterNot { it.buildingId == project.buildingId && it.locationId == place && it.repair == project.repair }
        if (used >= remaining - 1e-9) {
            s = s.copy(projects = others)
            s = if (a.repair) {
                updateStructures(s, place) { list -> list.map { if (it.buildingId == def.id) it.copy(condition = 1.0) else it } }
            } else {
                updateStructures(s, place) { list -> list + Structure(def.id) }
            }
            events += GameEvent.BuildingComplete(def.id, a.repair)
            s = logResults(s, listOf(ActionResult(a.id, true)))
            if (jobIndex != null) s = advanceJob(s, jobIndex, 1, events)
            return SpendOutcome(s, used, finished = true)
        }
        s = s.copy(projects = others + project.copy(workDone = project.workDone + used))
        return SpendOutcome(s, used, finished = false)
    }

    private fun updateStructures(s: GameState, place: String, f: (List<Structure>) -> List<Structure>): GameState =
        if (place == GameData.HOME) {
            val home = s.home ?: return s
            s.copy(home = home.copy(structures = f(home.structures)))
        } else {
            s.copy(facilities = s.facilities + (place to f(s.facilities[place] ?: emptyList())))
        }

    /** Remove the structure in this group at this place, returning part of its materials. */
    private fun tearDown(s: GameState, place: String, group: String, nowMs: Long, events: MutableList<GameEvent>): GameState {
        val old = GameRules.structuresAt(s, place).firstOrNull { it.def.group == group } ?: return s
        val fraction = GameRules.teardownReturn(s)
        val returned = old.def.materials
            .mapValues { (_, qty) -> kotlin.math.floor(qty * fraction).toLong() }
            .filterValues { it > 0 }
        val st = updateStructures(s, place) { list -> list.filterNot { it.def.group == group } }
        return addItems(st, returned, nowMs, events)
    }

    /** Upkeep: every structure loses condition as the player puts in effort (not real time). */
    private fun wearStructures(s: GameState, effort: Double, events: MutableList<GameEvent>): GameState {
        if (effort <= 0.0 || (s.home == null && s.facilities.isEmpty())) return s
        val loss = effort / Balance.EFFORT_PER_CONDITION_PERCENT * 0.01
        fun wear(list: List<Structure>): List<Structure> = list.map { st ->
            val c = (st.condition - loss).coerceAtLeast(0.0)
            if (c <= 0.0 && st.condition > 0.0) events += GameEvent.StructureRuined(st.buildingId)
            st.copy(condition = c)
        }
        return s.copy(
            home = s.home?.let { it.copy(structures = wear(it.structures)) },
            facilities = s.facilities.mapValues { (_, list) -> wear(list) },
        )
    }

    private fun performActions(
        state: GameState,
        a: Activity,
        n: Long,
        nowMs: Long,
        events: MutableList<GameEvent>,
    ): GameState {
        val campfire = GameRules.usesCampfire(state, a)
        val fail = GameRules.failChance(state, a)
        var s = state.copy(inventory = removeItems(state.inventory, a.inputs.mapValues { it.value.toLong() * n }))
        if (campfire) s = burnFuel(s, n)

        val perk = if (a.kind == ActivityKind.GATHER) {
            a.toolSlot?.let { GameRules.equippedGear(s, it)?.perk } ?: ToolPerk.NONE
        } else ToolPerk.NONE

        val gained = linkedMapOf<String, Long>()
        val log = mutableListOf<ActionResult>()
        val logFrom = n - Balance.RESULT_LOG_SIZE // only the last few actions are worth remembering
        val needsRolls = fail > 0.0 || perk != ToolPerk.NONE || a.outputs.any { it.chance < 1.0 }
        if (!needsRolls) {
            a.outputs.forEach { d -> gained[d.itemId] = (gained[d.itemId] ?: 0L) + d.quantity * n }
            val each = a.outputs.associate { it.itemId to it.quantity.toLong() }
            repeat(minOf(n, Balance.RESULT_LOG_SIZE.toLong()).toInt()) { log += ActionResult(a.id, true, each) }
        } else {
            for (i in 0L until n) {
                if (fail > 0.0 && rng.nextDouble() < fail) {
                    // Failed attempt: inputs are gone; scrap, burnt food or a byproduct instead.
                    a.failOutputs.forEach { d -> gained[d.itemId] = (gained[d.itemId] ?: 0L) + d.quantity }
                    if (i >= logFrom) log += ActionResult(a.id, false, a.failOutputs.associate { it.itemId to it.quantity.toLong() })
                    continue
                }
                val thisAction = linkedMapOf<String, Long>()
                for (d in a.outputs) {
                    if (d.chance < 1.0 && rng.nextDouble() >= d.chance) continue
                    var id = d.itemId
                    var qty = d.quantity.toLong()
                    when (perk) {
                        ToolPerk.DOUBLE_YIELD -> if (rng.nextDouble() < Balance.PERK_PROC_CHANCE) qty *= 2
                        ToolPerk.AUTO_PROCESS -> if (rng.nextDouble() < Balance.PERK_PROC_CHANCE) {
                            autoProcess(s, id, events)?.let { (newState, outputId) ->
                                s = newState
                                id = outputId
                            }
                        }
                        ToolPerk.NONE -> Unit
                    }
                    gained[id] = (gained[id] ?: 0L) + qty
                    thisAction[id] = (thisAction[id] ?: 0L) + qty
                }
                if (i >= logFrom) log += ActionResult(a.id, true, thisAction)
            }
        }
        return addItems(logResults(s, log), gained, nowMs, events)
    }

    /**
     * Demonite tools: turn one freshly gathered item into its processed form, if the player has the
     * level and the other ingredients. Grants the processing skill's XP.
     */
    private fun autoProcess(s: GameState, itemId: String, events: MutableList<GameEvent>): Pair<GameState, String>? {
        val recipe = GameData.autoProcessRecipes[itemId] ?: return null
        val skill = recipe.skill ?: return null
        if (s.levelOf(skill) < recipe.levelReq) return null
        val others = recipe.inputs - itemId
        if (others.any { (id, qty) -> s.countOf(id) < qty }) return null
        val output = recipe.outputs.firstOrNull()?.itemId ?: return null
        var st = s.copy(inventory = removeItems(s.inventory, others.mapValues { it.value.toLong() }))
        st = addXp(st, skill, recipe.xpPerAction, events)
        return st to output
    }

    /** Consume campfire fuel for n actions: current fire first, then the cheapest logs. */
    private fun burnFuel(s: GameState, n: Long): GameState {
        val inv = s.inventory.toMutableMap()
        var fire = s.fuelCarry
        val need = n.toDouble()
        for (w in Wood.entries) {
            while (fire < need) {
                val have = inv[w.logId] ?: 0L
                if (have <= 0L) break
                if (have == 1L) inv.remove(w.logId) else inv[w.logId] = have - 1
                fire += w.actionsPerLog
            }
        }
        return s.copy(inventory = inv, fuelCarry = (fire - need).coerceAtLeast(0.0))
    }

    private fun advanceJob(s: GameState, index: Int, done: Long, events: MutableList<GameEvent>): GameState {
        val job = s.queue.getOrNull(index) ?: return s
        val updated = job.copy(done = job.done + done)
        return if (updated.remaining == 0L) {
            events += GameEvent.JobComplete(job.activityId)
            s.copy(queue = s.queue.filterIndexed { i, _ -> i != index })
        } else {
            s.copy(queue = s.queue.mapIndexed { i, j -> if (i == index) updated else j })
        }
    }

    // ============================================================== xp, travel, items

    private fun addXp(
        state: GameState,
        skill: Skill,
        amount: Double,
        events: MutableList<GameEvent>,
        cascade: Boolean = true,
    ): GameState {
        if (amount <= 0.0) return state
        val before = state.levelOf(skill)
        val sum = state.sinceLastOpen
        var s = state.copy(
            xp = state.xp + (skill to state.xpOf(skill) + amount),
            sinceLastOpen = sum.copy(xp = sum.xp + (skill to (sum.xp[skill] ?: 0.0) + amount)),
        )
        val after = s.levelOf(skill)
        if (after > before) {
            events += GameEvent.LevelUp(skill, after)
            s = s.copy(sinceLastOpen = s.sinceLastOpen.copy(levelsReached = s.sinceLastOpen.levelsReached + (skill to after)))
        }
        if (cascade) {
            when (skill) {
                Skill.STRENGTH -> s = addXp(s, Skill.HEALTH, amount * Balance.HEALTH_FROM_STRENGTH, events, cascade = false)
                Skill.AGILITY -> s = addXp(s, Skill.HEALTH, amount * Balance.HEALTH_FROM_AGILITY, events, cascade = false)
                else -> Unit
            }
        }
        return s
    }

    private fun advanceTravel(state: GameState, meters: Double, events: MutableList<GameEvent>): GameState {
        val travel = state.travel ?: return state
        if (meters <= 0.0) return state
        val progressed = travel.copy(progressMeters = travel.progressMeters + meters)
        return if (progressed.remainingMeters <= 0.0) {
            events += GameEvent.Arrived(travel.toId)
            if (state.move?.toTownId == travel.toId && state.home != null) events += GameEvent.HomeMoved(travel.toId)
            // Queued jobs carry over and run here if they can; so does a selection planned on the way.
            val arrived = GameRules.arrivalState(state.copy(travel = progressed)) ?: return state
            arrived.copy(sinceLastOpen = state.sinceLastOpen.copy(arrivals = state.sinceLastOpen.arrivals + travel.toId))
        } else {
            state.copy(travel = progressed)
        }
    }

    /**
     * Route new items: existing stack or free slot → inventory; else bank (if here); else ground.
     */
    private fun addItems(
        state: GameState,
        items: Map<String, Long>,
        nowMs: Long,
        events: MutableList<GameEvent>,
    ): GameState {
        var s = state
        for ((id, qty) in items) {
            if (qty <= 0) continue
            if (id == GameData.COINS) { // coins live in the purse, not a slot
                s = s.copy(coins = s.coins + qty, sinceLastOpen = s.sinceLastOpen.copy(items = addTo(s.sinceLastOpen.items, id, qty)))
                events += GameEvent.ItemsGained(id, qty, ItemDestination.INVENTORY)
                continue
            }
            val dest = when {
                GameRules.hasRoomFor(s, id) -> ItemDestination.INVENTORY
                GameRules.canUseBank(s) -> ItemDestination.BANK
                else -> ItemDestination.GROUND
            }
            s = when (dest) {
                ItemDestination.INVENTORY -> s.copy(inventory = addTo(s.inventory, id, qty))
                ItemDestination.BANK -> s.copy(bank = addTo(s.bank, id, qty))
                ItemDestination.GROUND -> s.copy(ground = dropOnGround(s.ground, s.locationId, id, qty, nowMs))
            }
            val sum = s.sinceLastOpen
            s = s.copy(
                sinceLastOpen = sum.copy(
                    items = addTo(sum.items, id, qty),
                    groundItems = if (dest == ItemDestination.GROUND) addTo(sum.groundItems, id, qty) else sum.groundItems,
                )
            )
            events += GameEvent.ItemsGained(id, qty, dest)
        }
        return s
    }

    private fun dropOnGround(
        ground: List<GroundStack>,
        locationId: String,
        itemId: String,
        qty: Long,
        nowMs: Long,
    ): List<GroundStack> {
        val expires = nowMs + Balance.GROUND_ITEM_LIFETIME_MS
        val i = ground.indexOfFirst { it.locationId == locationId && it.itemId == itemId }
        return if (i >= 0) {
            ground.mapIndexed { j, g -> if (j == i) g.copy(quantity = g.quantity + qty, expiresAtEpochMs = expires) else g }
        } else {
            ground + GroundStack(locationId, itemId, qty, expires)
        }
    }

    private fun pruneGround(s: GameState, nowMs: Long): GameState =
        if (s.ground.none { it.expiresAtEpochMs <= nowMs }) s
        else s.copy(ground = s.ground.filter { it.expiresAtEpochMs > nowMs })

    private fun addTo(map: Map<String, Long>, id: String, qty: Long): Map<String, Long> =
        map + (id to (map[id] ?: 0L) + qty)

    private fun removeItems(map: Map<String, Long>, remove: Map<String, Long>): Map<String, Long> {
        if (remove.isEmpty()) return map
        val out = map.toMutableMap()
        remove.forEach { (id, qty) ->
            val left = (out[id] ?: 0L) - qty
            if (left > 0) out[id] = left else out.remove(id)
        }
        return out
    }
}
