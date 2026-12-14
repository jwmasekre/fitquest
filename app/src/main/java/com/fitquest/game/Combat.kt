package com.fitquest.game

import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

/** Style modifiers (DESIGN.md 3.6). incoming applies to damage taken from enemies that can reach you. */
data class StyleMods(val accuracy: Double, val damage: Double, val speed: Double, val incoming: Double)

data class PlayerCombatStats(
    val accuracy: Double,
    val evasion: Double,
    val minHit: Int,
    val maxHit: Int,
    val armorPen: Double,
    val armor: Double,
    val interval: Double,
    val ranged: Boolean,
)

/** How an enemy's attacks land against the player's current style. */
data class Exposure(val canReach: Boolean, val hitChanceMult: Double, val damageMult: Double)

object CombatMath {

    fun styleMods(style: CombatStyle): StyleMods = when (style) {
        CombatStyle.LIGHT -> StyleMods(accuracy = 1.15, damage = 0.8, speed = 0.8, incoming = 1.0)
        CombatStyle.HEAVY -> StyleMods(accuracy = 0.9, damage = 1.3, speed = 1.25, incoming = 1.0)
        CombatStyle.DEFENSIVE -> StyleMods(accuracy = 1.0, damage = 0.75, speed = 1.0, incoming = 0.7)
        CombatStyle.CLOSE -> StyleMods(accuracy = 1.2, damage = 1.0, speed = 1.0, incoming = 1.0)
        CombatStyle.MEDIUM -> StyleMods(accuracy = 1.0, damage = 1.0, speed = 1.0, incoming = 1.0)
        CombatStyle.LONG -> StyleMods(accuracy = 0.75, damage = 1.0, speed = 1.1, incoming = 1.0)
    }

    fun exposure(style: CombatStyle, enemy: Enemy): Exposure {
        val mods = styleMods(style)
        return when (style) {
            CombatStyle.CLOSE ->
                if (enemy.rangedAttacker) Exposure(true, 1.0, 1.0) else Exposure(true, 1.0, 1.25)
            CombatStyle.MEDIUM ->
                if (enemy.rangedAttacker) Exposure(true, 1.0, 1.0) else Exposure(true, 0.5, 1.0)
            CombatStyle.LONG ->
                if (enemy.rangedAttacker) Exposure(true, 1.0, 0.6) else Exposure(false, 0.0, 0.0)
            else -> Exposure(true, 1.0, mods.incoming)
        }
    }

    /** OSRS-style accuracy roll. */
    fun hitChance(attack: Double, defence: Double): Double =
        if (attack > defence) 1.0 - (defence + 2.0) / (2.0 * (attack + 1.0))
        else attack / (2.0 * (defence + 1.0))

    fun damageReduction(armor: Double, penetration: Double): Double {
        val effective = (armor * (1.0 - penetration)).coerceAtLeast(0.0)
        return effective / (effective + Balance.ARMOR_CONSTANT)
    }

    private fun armorPieces(s: GameState): List<Equipment> {
        val ranged = GameRules.equippedGear(s, EquipSlot.WEAPON)?.ranged == true
        return EquipSlot.entries
            .filter { it.isArmor && !(ranged && it == EquipSlot.SHIELD) } // bows are two-handed
            .mapNotNull { GameRules.equippedGear(s, it) }
    }

    /** Skill level plus armor bonuses (demonite, aetherite, demonskin) and potions. Never below 1. */
    fun effectiveLevel(s: GameState, skill: Skill): Double =
        (s.levelOf(skill) + armorPieces(s).sumOf { it.levelBonus[skill] ?: 0.0 } + GameRules.levelBoost(s, skill))
            .coerceAtLeast(1.0)

    fun playerStats(s: GameState, ammo: Ammo?): PlayerCombatStats {
        val weapon = GameRules.equippedGear(s, EquipSlot.WEAPON)
        val style = GameRules.currentStyle(s)
        val mods = styleMods(style)
        val ranged = weapon?.ranged == true
        val pieces = armorPieces(s)

        val accuracyLevel = effectiveLevel(s, if (ranged) Skill.RANGED else Skill.ATTACK)
        val strength = effectiveLevel(s, Skill.STRENGTH)
        val agility = effectiveLevel(s, Skill.AGILITY)
        val defense = effectiveLevel(s, Skill.DEFENSE)

        val power = (weapon?.power ?: 0) + if (ranged) (ammo?.power ?: 0) else 0
        val rawMax = floor(0.5 + (strength + 8) * (64 + power) / 640.0)
        val maxHit = floor(rawMax * mods.damage).toInt().coerceAtLeast(1)
        val minHit = floor(maxHit * accuracyLevel / (accuracyLevel + Balance.MIN_HIT_CONSTANT)).toInt()

        return PlayerCombatStats(
            accuracy = (accuracyLevel + 8) * (64 + (weapon?.accuracy ?: 0)) * mods.accuracy,
            evasion = (agility + 8) * (64 + pieces.sumOf { it.evasion }),
            minHit = minHit,
            maxHit = maxHit,
            armorPen = (strength * Balance.ARMOR_PEN_PER_STRENGTH).coerceAtMost(0.6),
            armor = defense * 2 + pieces.sumOf { it.armor },
            interval = ((weapon?.interval ?: 2.4) * (1 - agility / Balance.AGILITY_SPEED_DIVISOR) * mods.speed)
                .coerceAtLeast(Balance.MIN_ATTACK_INTERVAL),
            ranged = ranged,
        )
    }

    fun enemyAccuracy(e: Enemy): Double = (e.attack + 8) * 64.0
    fun enemyEvasion(e: Enemy): Double = (e.agility + 8) * 64.0

    fun regenPerSecond(maxHp: Int): Double = Balance.HP_REGEN_FLAT + Balance.HP_REGEN_FRACTION * maxHp

    /** Best arrows in the inventory (highest tier first). */
    fun bestAmmo(inventory: Map<String, Long>): Ammo? =
        GameData.ammo.values.filter { (inventory[it.itemId] ?: 0L) > 0 }.maxByOrNull { it.tier }
}

data class CombatResult(
    /** Fight time actually used (less than offered if a kill target, defeat or lack of arrows ended it). */
    val seconds: Double,
    val kills: Long,
    val drops: Map<String, Long>,
    val foodEaten: Map<String, Long>,
    val arrowsBroken: Map<String, Long>,
    val damageTaken: Double,
    val hpMissing: Double,
    val fight: Fight?,
    val defeated: Boolean,
    val outOfArrows: Boolean,
)

/**
 * Event-driven fight simulation. The player and enemy attack on their own intervals; HP
 * regenerates continuously; food is eaten automatically below the player's threshold.
 */
class CombatSim(private val rng: Random) {

    fun run(s: GameState, enemy: Enemy, seconds: Double, maxKills: Long): CombatResult {
        val inv = s.inventory.toMutableMap()
        val maxHp = s.maxHp.toDouble()
        val regen = CombatMath.regenPerSecond(s.maxHp)
        val style = GameRules.currentStyle(s)
        val exposure = CombatMath.exposure(style, enemy)
        val enemyAcc = CombatMath.enemyAccuracy(enemy)
        val enemyEva = CombatMath.enemyEvasion(enemy)
        val rangedLevel = s.levelOf(Skill.RANGED)

        var ammo = if (GameRules.equippedGear(s, EquipSlot.WEAPON)?.ranged == true) CombatMath.bestAmmo(inv) else null
        var stats = CombatMath.playerStats(s, ammo)
        val enemyReduction = CombatMath.damageReduction(enemy.armor.toDouble(), stats.armorPen)
        val playerHitChance = CombatMath.hitChance(stats.accuracy, enemyEva)
        val enemyHitChance = CombatMath.hitChance(enemyAcc, stats.evasion) * exposure.hitChanceMult
        val playerReduction = CombatMath.damageReduction(stats.armor, 0.0)

        var hp = s.currentHp
        var enemyHp = s.fight?.takeIf { it.enemyId == enemy.id }?.enemyHp ?: enemy.hp
        var t = 0.0
        var playerNext = 0.0
        var enemyNext = enemy.interval * rng.nextDouble()
        var kills = 0L
        var taken = 0.0
        var defeated = false
        var outOfArrows = false
        val drops = linkedMapOf<String, Long>()
        val eaten = linkedMapOf<String, Long>()
        val broken = linkedMapOf<String, Long>()

        fun bestFood(): Item? = inv.entries
            .filter { it.value > 0 }
            .mapNotNull { GameData.items[it.key] }
            .filter { it.healAmount > 0 }
            .maxByOrNull { it.healAmount }

        if (stats.ranged && ammo == null) outOfArrows = true

        while (!outOfArrows && !defeated && kills < maxKills) {
            val next = min(playerNext, enemyNext)
            if (next > seconds) {
                hp = min(maxHp, hp + (seconds - t) * regen)
                t = seconds
                break
            }
            hp = min(maxHp, hp + (next - t) * regen)
            t = next

            if (playerNext <= enemyNext) {
                // ---- player attacks
                val currentAmmo = ammo
                if (stats.ranged) {
                    if (currentAmmo == null || (inv[currentAmmo.itemId] ?: 0L) <= 0L) {
                        ammo = CombatMath.bestAmmo(inv)
                        if (ammo == null) { outOfArrows = true; break }
                        stats = CombatMath.playerStats(s, ammo)
                        continue
                    }
                }
                playerNext += stats.interval
                val hit = rng.nextDouble() < playerHitChance
                if (currentAmmo != null) {
                    val armorFactor = if (hit) 1.0 + enemy.armor / (enemy.armor + Balance.ARMOR_CONSTANT) else 1.0
                    val breakChance = currentAmmo.baseBreakChance *
                        (1.0 - rangedLevel / Balance.ARROW_BREAK_RANGED_DIVISOR) * armorFactor
                    if (rng.nextDouble() < breakChance) {
                        inv[currentAmmo.itemId] = (inv[currentAmmo.itemId] ?: 0L) - 1
                        broken[currentAmmo.itemId] = (broken[currentAmmo.itemId] ?: 0L) + 1
                    }
                }
                if (hit) {
                    val roll = stats.minHit + rng.nextInt(stats.maxHit - stats.minHit + 1)
                    val dmg = (roll * (1.0 - enemyReduction)).roundToLong().coerceAtLeast(1L).toInt()
                    enemyHp -= dmg
                    if (enemyHp <= 0) {
                        kills++
                        for (d in enemy.drops) {
                            if (d.chance >= 1.0 || rng.nextDouble() < d.chance) {
                                drops[d.itemId] = (drops[d.itemId] ?: 0L) + d.quantity
                            }
                        }
                        enemyHp = enemy.hp
                        enemyNext = t + Balance.ENEMY_RESPAWN_SECONDS + enemy.interval * rng.nextDouble()
                        playerNext = maxOf(playerNext, t + Balance.ENEMY_RESPAWN_SECONDS)
                    }
                }
            } else {
                // ---- enemy attacks
                enemyNext += enemy.interval
                if (exposure.canReach && rng.nextDouble() < enemyHitChance) {
                    val roll = rng.nextInt(enemy.maxHit + 1)
                    if (roll > 0) {
                        val dmg = (roll * (1.0 - playerReduction) * exposure.damageMult).roundToLong().coerceAtLeast(1L)
                        hp -= dmg
                        taken += dmg
                    }
                }
                if (hp < maxHp * s.autoEatThreshold) {
                    bestFood()?.let { food ->
                        inv[food.id] = (inv[food.id] ?: 0L) - 1
                        eaten[food.id] = (eaten[food.id] ?: 0L) + 1
                        hp = min(maxHp, hp + food.healAmount)
                        playerNext += Balance.EAT_DELAY_SECONDS
                    }
                }
                if (hp <= 0.0) defeated = true
            }
        }

        return CombatResult(
            seconds = t,
            kills = kills,
            drops = drops,
            foodEaten = eaten,
            arrowsBroken = broken,
            damageTaken = taken,
            hpMissing = if (defeated) maxHp else (maxHp - hp).coerceAtLeast(0.0),
            fight = if (!defeated && enemyHp < enemy.hp) Fight(enemy.id, enemyHp) else null,
            defeated = defeated,
            outOfArrows = outOfArrows,
        )
    }
}
