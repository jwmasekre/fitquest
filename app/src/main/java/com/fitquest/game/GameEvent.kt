package com.fitquest.game

enum class ItemDestination { INVENTORY, BANK, GROUND }

sealed interface GameEvent {
    val title: String
    val body: String
    /** Whether a background sync should raise a notification for this. */
    val notify: Boolean

    data class LevelUp(val skill: Skill, val newLevel: Int) : GameEvent {
        override val title get() = "${skill.displayName} level $newLevel!"
        override val body get() = "Congratulations, you just advanced a ${skill.displayName} level."
        override val notify get() = true
    }

    data class Arrived(val locationId: String) : GameEvent {
        private val name get() = GameData.locations[locationId]?.name ?: locationId
        override val title get() = "Arrived at $name"
        override val body get() = "Calories burned here now go toward your activities."
        override val notify get() = true
    }

    data class ItemsGained(val itemId: String, val quantity: Long, val destination: ItemDestination) : GameEvent {
        private val name get() = GameData.itemName(itemId)
        override val title get() = when (destination) {
            ItemDestination.INVENTORY -> "+$quantity $name"
            ItemDestination.BANK -> "+$quantity $name (to bank)"
            ItemDestination.GROUND -> "Inventory full: $quantity $name dropped"
        }
        override val body get() = when (destination) {
            ItemDestination.GROUND -> "Dropped items stay on the ground for 24 hours."
            else -> title
        }
        override val notify get() = destination == ItemDestination.GROUND
    }

    data class Defeated(val enemyId: String, val respawnedAt: String?) : GameEvent {
        private val enemy get() = GameData.enemies[enemyId]?.name ?: enemyId
        override val title get() = "Defeated by a $enemy"
        override val body get() = respawnedAt
            ?.let { "You woke up in ${GameData.locations[it]?.name ?: it} with full health." }
            ?: "You retreated and switched to skilling until your health recovers."
        override val notify get() = true
    }

    data class BuildingComplete(val buildingId: String, val repair: Boolean) : GameEvent {
        private val name get() = GameData.buildings[buildingId]?.name ?: buildingId
        override val title get() = if (repair) "Repaired: $name" else "Built: $name"
        override val body get() = if (repair) "Back in full working order." else "Construction complete."
        override val notify get() = true
    }

    data class StructureRuined(val buildingId: String) : GameEvent {
        private val name get() = GameData.buildings[buildingId]?.name ?: buildingId
        override val title get() = "$name has fallen into ruin"
        override val body get() = "It won't work until it's repaired."
        override val notify get() = true
    }

    data class HomeMoved(val townId: String) : GameEvent {
        private val name get() = GameData.locations[townId]?.name ?: townId
        override val title get() = "Moved into your new home in $name"
        override val body get() = "Everything was rebuilt just as it was. This is your new respawn point."
        override val notify get() = true
    }

    data class Kills(val enemyId: String, val count: Long) : GameEvent {
        private val name get() = GameData.enemies[enemyId]?.name ?: enemyId
        override val title get() = "Defeated $count × $name"
        override val body get() = title
        override val notify get() = false
    }

    data class QuestComplete(val questId: String) : GameEvent {
        private val name get() = Quests.all[questId]?.name ?: questId
        override val title get() = "Quest complete: $name"
        override val body get() = Quests.all[questId]?.next?.let { "New quest: ${Quests.all[it]?.name}" } ?: "Rewards collected."
        override val notify get() = true
    }

    data class BuffExpired(val potionId: String) : GameEvent {
        private val name get() = GameData.itemName(potionId)
        override val title get() = "$name wore off"
        override val body get() = "Drink another to keep the effect going."
        override val notify get() = true
    }

    data class JobComplete(val activityId: String) : GameEvent {
        private val name get() = GameData.activities[activityId]?.name ?: activityId
        override val title get() = "Job complete: $name"
        override val body get() = "Moving on to the next job in your queue."
        override val notify get() = true
    }
}
