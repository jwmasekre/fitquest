package com.fitquest.game

import kotlinx.serialization.Serializable

enum class SkillCategory(val displayName: String) {
    COMBAT("Combat"),
    GATHERING("Gathering"),
    PROCESSING("Processing"),
}

@Serializable
enum class Skill(val displayName: String, val category: SkillCategory) {
    ATTACK("Attack", SkillCategory.COMBAT),
    STRENGTH("Strength", SkillCategory.COMBAT),
    DEFENSE("Defense", SkillCategory.COMBAT),
    RANGED("Ranged", SkillCategory.COMBAT),
    HEALTH("Health", SkillCategory.COMBAT),
    AGILITY("Agility", SkillCategory.COMBAT),

    MINING("Mining", SkillCategory.GATHERING),
    WOODCUTTING("Woodcutting", SkillCategory.GATHERING),
    FISHING("Fishing", SkillCategory.GATHERING),
    HUNTING("Hunting", SkillCategory.GATHERING),
    FORAGING("Foraging", SkillCategory.GATHERING),
    FARMING("Farming", SkillCategory.GATHERING),

    COOKING("Cooking", SkillCategory.PROCESSING),
    SMITHING("Smithing", SkillCategory.PROCESSING),
    CRAFTING("Crafting", SkillCategory.PROCESSING),
    ALCHEMY("Alchemy", SkillCategory.PROCESSING),
    ENCHANTING("Enchanting", SkillCategory.PROCESSING),
    CONSTRUCTION("Construction", SkillCategory.PROCESSING),
}

/** Melee styles train Attack/Strength/Defense; every ranged style trains Ranged. */
@Serializable
enum class CombatStyle(val displayName: String, val trains: Skill, val ranged: Boolean) {
    LIGHT("Light", Skill.ATTACK, ranged = false),
    HEAVY("Heavy", Skill.STRENGTH, ranged = false),
    DEFENSIVE("Defensive", Skill.DEFENSE, ranged = false),
    CLOSE("Close", Skill.RANGED, ranged = true),
    MEDIUM("Medium", Skill.RANGED, ranged = true),
    LONG("Long", Skill.RANGED, ranged = true),
}
