package com.fitquest.game

import kotlinx.serialization.Serializable

/** What a quest step asks for. State conditions are checked directly; counters come from events. */
sealed interface QuestCondition {
    /** Health Connect access granted and the first sync done. */
    data object HealthLinked : QuestCondition

    /** Standing at a location (not travelling). */
    data class AtLocation(val locationId: String) : QuestCondition

    /** Gain these items (by any means) while the step is active. */
    data class Gain(val items: Map<String, Int>) : QuestCondition

    /** Defeat this many of an enemy while the step is active. */
    data class Defeat(val enemyId: String, val count: Int) : QuestCondition

    /** Have anything in the bank. */
    data object BankNotEmpty : QuestCondition

    /** Have at least this many jobs queued. */
    data class QueueSize(val count: Int) : QuestCondition
}

data class QuestStep(val text: String, val condition: QuestCondition)

data class QuestReward(
    val items: Map<String, Long> = emptyMap(),
    val coins: Long = 0,
    val xp: Map<Skill, Double> = emptyMap(),
)

data class Quest(
    val id: String,
    val name: String,
    val description: String,
    val steps: List<QuestStep>,
    val reward: QuestReward = QuestReward(),
    /** Quest that starts when this one is done. */
    val next: String? = null,
)

/** The active quest's progress. counters hold item/enemy tallies for the current step. */
@Serializable
data class QuestState(
    val questId: String,
    val stepIndex: Int = 0,
    val counters: Map<String, Long> = emptyMap(),
)

object Quests {
    const val FIRST = "getting_started"

    private val tutorial = listOf(
        Quest(
            "getting_started", "Getting Started",
            "Your adventure runs on real-world activity. Link Health Connect so your calories and steps count.",
            listOf(QuestStep("Grant Health Connect access", QuestCondition.HealthLinked)),
            QuestReward(items = mapOf("bluegill" to 10L), coins = 25),
            next = "off_the_beaten_path",
        ),
        Quest(
            "off_the_beaten_path", "Off the Beaten Path",
            "Qadu March is about a kilometer from Llano. Pick it under Travel on the World tab, then go for a " +
                "walk. Calories you burn on the way train Agility, and Agility lets you take longer routes.",
            listOf(QuestStep("Travel to Qadu March", QuestCondition.AtLocation("qadu_march"))),
            QuestReward(xp = mapOf(Skill.AGILITY to 50.0)),
            next = "rock_solid",
        ),
        Quest(
            "rock_solid", "Rock Solid",
            "Copper and tin make bronze. Mine some of each with your wooden pickaxe: tap Do on a rock, " +
                "or leave it on auto and it'll train your lowest skill.",
            listOf(QuestStep("Mine copper and tin ore", QuestCondition.Gain(mapOf("copper_ore" to 10, "tin_ore" to 10)))),
            QuestReward(items = mapOf("raw_bluegill" to 10L)),
            next = "fire_it_up",
        ),
        Quest(
            "fire_it_up", "Fire It Up",
            "There's no kitchen out here, but logs make a campfire. Gather some scrapwood, then cook the raw " +
                "bluegill you were given. Cooking at a campfire burns more often than at a range.",
            listOf(
                QuestStep("Gather scrapwood logs", QuestCondition.Gain(mapOf("scrapwood_logs" to 5))),
                QuestStep("Cook bluegill", QuestCondition.Gain(mapOf("bluegill" to 5))),
            ),
            QuestReward(xp = mapOf(Skill.COOKING to 50.0)),
            next = "pest_control",
        ),
        Quest(
            "pest_control", "Pest Control",
            "Giant rats are overrunning the March. Pick a combat style (Light trains Attack, Heavy trains " +
                "Strength, Defensive trains Defense) and keep some food on you: you'll eat automatically when hurt.",
            listOf(QuestStep("Defeat giant rats", QuestCondition.Defeat("giant_rat", 5))),
            QuestReward(items = mapOf("scrapwood_shortbow" to 1L, "bronze_arrow" to 50L), coins = 50),
            next = "safe_keeping",
        ),
        Quest(
            "safe_keeping", "Safe Keeping",
            "Your inventory only has so many slots. Head back to Llano and put something in the bank. " +
                "When your inventory is full in a bank town, new items go there automatically.",
            listOf(
                QuestStep("Return to Llano", QuestCondition.AtLocation("llano")),
                QuestStep("Deposit something in the bank", QuestCondition.BankNotEmpty),
            ),
            QuestReward(coins = 100),
            next = "plan_ahead",
        ),
        Quest(
            "plan_ahead", "Plan Ahead",
            "You can queue jobs so your calories flow from one task to the next. Queue \"Smelt bronze bar\" " +
                "and one more job from the World tab.",
            listOf(QuestStep("Have two jobs in your queue", QuestCondition.QueueSize(2))),
            QuestReward(xp = mapOf(Skill.SMITHING to 50.0)),
            next = "hot_metal",
        ),
        Quest(
            "hot_metal", "Hot Metal",
            "Smelt your ore into bronze bars at the Llano furnace, then smith yourself proper tools at the " +
                "anvil. Failed attempts leave scrap: two scrap re-smelt into a bar.",
            listOf(
                QuestStep(
                    "Smith a bronze pickaxe and a bronze axe",
                    QuestCondition.Gain(mapOf("bronze_pickaxe" to 1, "bronze_axe" to 1)),
                ),
            ),
            QuestReward(coins = 200, xp = mapOf(Skill.SMITHING to 100.0)),
            next = null,
        ),
    )

    val all: Map<String, Quest> = tutorial.associateBy { it.id }

    fun isMet(s: GameState, condition: QuestCondition, counters: Map<String, Long>): Boolean = when (condition) {
        QuestCondition.HealthLinked -> s.healthLinked
        is QuestCondition.AtLocation -> !s.isTravelling && s.locationId == condition.locationId
        is QuestCondition.Gain -> condition.items.all { (id, qty) -> (counters[id] ?: 0L) >= qty }
        is QuestCondition.Defeat -> (counters[condition.enemyId] ?: 0L) >= condition.count
        QuestCondition.BankNotEmpty -> s.bank.isNotEmpty()
        is QuestCondition.QueueSize -> s.queue.size >= condition.count
    }

    /** Add this batch of events to the step's counters. */
    fun tally(condition: QuestCondition, counters: Map<String, Long>, events: List<GameEvent>): Map<String, Long> {
        val out = counters.toMutableMap()
        for (e in events) {
            when {
                condition is QuestCondition.Gain && e is GameEvent.ItemsGained && e.itemId in condition.items ->
                    out[e.itemId] = (out[e.itemId] ?: 0L) + e.quantity
                condition is QuestCondition.Defeat && e is GameEvent.Kills && e.enemyId == condition.enemyId ->
                    out[e.enemyId] = (out[e.enemyId] ?: 0L) + e.count
            }
        }
        return out
    }

    /** "Mine copper and tin ore (Copper ore 4/10, Tin ore 10/10)" style progress for the UI. */
    fun progressText(s: GameState, step: QuestStep, counters: Map<String, Long>): String = when (val c = step.condition) {
        is QuestCondition.Gain -> step.text + " (" + c.items.entries.joinToString { (id, qty) ->
            "${GameData.itemName(id)} ${minOf(counters[id] ?: 0L, qty.toLong())}/$qty"
        } + ")"
        is QuestCondition.Defeat -> step.text + " (${minOf(counters[c.enemyId] ?: 0L, c.count.toLong())}/${c.count})"
        is QuestCondition.QueueSize -> step.text + " (${minOf(s.queue.size, c.count)}/${c.count})"
        else -> step.text
    }
}
