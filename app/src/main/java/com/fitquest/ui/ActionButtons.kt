package com.fitquest.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fitquest.game.Activity
import com.fitquest.game.ActivityKind
import com.fitquest.game.GameData
import com.fitquest.game.GameRules
import com.fitquest.game.GameState
import com.fitquest.game.Skill

/*
 * The World tab's button layout (DESIGN.md 24), an alternative to the collapsible lists.
 *
 *   Gather:  skill buttons → that skill's spots here
 *   Fight:   enemies
 *   Process: skill buttons → (Smithing, Crafting: material buttons →) recipes
 *   Build:   builds
 *   Shops:   shop buttons → stock
 *
 * Spot, enemy and recipe tiles show an icon, "your level / required level" and what each action
 * uses. Tiles that can't be done are grayed out. Tapping one opens its details (Do, Queue).
 *
 * Icons are drawables found by name in res/drawable-nodpi, so new art needs no code changes:
 *   skill_<skill>       skill_fishing
 *   activity_<id>       activity_pond_bluegill   (optional: overrides the item icon)
 *   item_<item id>      item_raw_bluegill, item_bronze_bar   (spots and recipes use their first output)
 *   enemy_<id>          enemy_goblin
 *   building_<id>       building_furnace
 *   material_<name>     material_bronze, material_flax_cloth
 *   shop_<type>         shop_general, shop_smithy
 * Anything without an icon shows the first few letters of its name.
 */

/** Sections keys for the activity details dialog, which MainScreen hosts. */
internal const val OPEN_ACTIVITY = "open_activity"
internal const val OPEN_AHEAD = "open_ahead"

private const val GROUP_COLUMNS = 4
private const val TILE_COLUMNS = 2

/** Drawable ids by name; first that exists wins, 0 when none do. */
@Composable
private fun drawableId(names: List<String>): Int {
    val context = LocalContext.current
    return remember(names) {
        names.firstNotNullOfOrNull { name ->
            @Suppress("DiscouragedApi") // name lookup is deliberate: missing icons fall back to text
            context.resources.getIdentifier(name, "drawable", context.packageName).takeIf { it != 0 }
        } ?: 0
    }
}

/** An icon from [names], or [fallback]'s first few letters on a tile. */
@Composable
internal fun GameIcon(names: List<String>, fallback: String, size: Dp) {
    val id = drawableId(names)
    if (id != 0) {
        Image(painterResource(id), contentDescription = fallback, modifier = Modifier.size(size))
    } else {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(size),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    fallback.take(if (size < 24.dp) 2 else 5),
                    style = if (size < 24.dp) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

private fun iconNames(a: Activity): List<String> = buildList {
    add("activity_${a.id}")
    if (a.id in GameData.enemies) add("enemy_${a.id}")
    a.buildingId?.let { add("building_$it") }
    a.outputs.forEach { add("item_${it.itemId}") }
}

/**
 * Short names for icon-less tiles: drops the words every name in the group starts with ("Bronze"
 * under Bronze, "Cook" under Cooking), so the letters left tell the tiles apart.
 */
private fun shortLabels(names: List<String>): List<String> {
    val words = names.map { it.split(' ', '(').filter(String::isNotBlank) }
    var common = 0
    while (words.size > 1 && words.all { it.size > common + 1 } && words.map { it[common].lowercase() }.distinct().size == 1) common++
    return words.map { w -> w.drop(common).joinToString(" ").replaceFirstChar { it.uppercase() } }
}

/** Rows of [columns] equal-width cells. */
private fun <T> LazyListScope.grid(key: String, entries: List<T>, columns: Int, cell: @Composable (T, Modifier) -> Unit) {
    items(entries.chunked(columns), key = { row -> "$key:" + entries.indexOf(row.first()) }) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { cell(it, Modifier.weight(1f)) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** A square-ish button that opens a group: a skill, a material or a shop. */
@Composable
private fun GroupButton(icons: List<String>, label: String, caption: String, picked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Card(
        modifier.clickable(onClick = onClick),
        border = if (picked) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            GameIcon(icons, label, 40.dp)
            Text(caption, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

/** A spot, enemy, recipe or build: icon, your level / required level, and what it uses. */
@Composable
private fun ActionTile(view: GameState, a: Activity, label: String, modifier: Modifier, onClick: () -> Unit) {
    val usable = GameRules.blocker(view, a) == null || GameRules.projectFor(view, a) != null
    val enemy = GameData.enemies[a.id]
    val skill = GameRules.trainedSkill(view, a)
    val building = a.buildingId?.let { GameData.buildings[it] }
    val uses = when {
        building == null -> a.inputs
        a.repair -> GameRules.repairMaterials(building)
        else -> building.materials
    }
    Card(
        modifier.alpha(if (usable) 1f else 0.4f).clickable(onClick = onClick),
        border = if (view.selectedActivityId == a.id) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            GameIcon(iconNames(a), label, 40.dp)
            Spacer(Modifier.width(8.dp))
            Column {
                if (enemy != null) {
                    Text("Lv ${enemy.combatLevel}", style = MaterialTheme.typography.labelLarge)
                } else {
                    val level = view.levelOf(skill)
                    Text(
                        "$level/${a.levelReq}",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (level < a.levelReq) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                }
                if (uses.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        uses.entries.take(3).forEach { (itemId, count) ->
                            Text("$count", style = MaterialTheme.typography.labelSmall)
                            GameIcon(listOf("item_$itemId"), GameData.itemName(itemId), 16.dp)
                            Spacer(Modifier.width(2.dp))
                        }
                        if (uses.size > 3) Text("…", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/** Tiles for [list], two to a row; tapping one opens its details. */
private fun LazyListScope.tiles(key: String, list: List<Activity>, view: GameState, sections: Sections, ahead: Boolean) {
    val labels = shortLabels(list.map { it.name })
    grid(key, list.indices.toList(), TILE_COLUMNS) { i, modifier ->
        ActionTile(view, list[i], labels[i], modifier) {
            sections.setPick(OPEN_AHEAD, if (ahead) "1" else null)
            sections.setPick(OPEN_ACTIVITY, list[i].id)
        }
    }
}

/** Skill buttons for [list]; the picked skill's activities follow, via [content]. */
private fun LazyListScope.skillPicker(
    key: String,
    list: List<Activity>,
    view: GameState,
    sections: Sections,
    skillOf: (Activity) -> Skill?,
    content: LazyListScope.(Skill, List<Activity>) -> Unit,
) {
    val bySkill = list.groupBy(skillOf).filterKeys { it != null }.mapKeys { it.key!! }.toSortedMap(compareBy<Skill> { it.ordinal })
    val picked = sections.pick(key)?.let { name -> bySkill.keys.firstOrNull { it.name == name } }
    grid(key, bySkill.keys.toList(), GROUP_COLUMNS) { skill, modifier ->
        val acts = bySkill.getValue(skill)
        val ready = acts.count { GameRules.blocker(view, it) == null }
        GroupButton(
            listOf("skill_${skill.name.lowercase()}"), skill.displayName, "$ready/${acts.size}",
            picked == skill, modifier,
        ) { sections.togglePick(key, skill.name) }
    }
    if (picked != null) content(picked, bySkill.getValue(picked))
}

internal fun LazyListScope.actionButtonSections(
    game: GameState,
    view: GameState,
    vm: MainViewModel,
    sections: Sections,
    keyPrefix: String,
) {
    val ahead = keyPrefix.isNotEmpty()
    val visible = GameRules.visibleActivities(view)

    val gather = visible.filter { it.kind == ActivityKind.GATHER }
    if (gather.isNotEmpty()) section(keyPrefix + "b_gather", "Gather", sections, defaultOpen = true) {
        skillPicker(keyPrefix + "b_gather", gather, view, sections, { it.skill }) { skill, acts ->
            tiles(keyPrefix + "b_gather_" + skill.name, acts.sortedBy { it.levelReq }, view, sections, ahead)
        }
    }

    val fight = visible.filter { it.kind == ActivityKind.COMBAT }
    if (fight.isNotEmpty()) section(keyPrefix + "b_fight", "Fight", sections, defaultOpen = false) {
        item(key = keyPrefix + "b_styles") { StyleChips(game, vm) }
        item(key = keyPrefix + "b_combat_settings") { CombatSettings(game, vm) }
        tiles(keyPrefix + "b_fight_tiles", fight.sortedBy { GameData.enemies[it.id]?.combatLevel ?: 0 }, view, sections, ahead)
    }

    val process = visible.filter { it.kind == ActivityKind.PROCESS }
    if (process.isNotEmpty()) section(keyPrefix + "b_process", "Process", sections, defaultOpen = false) {
        skillPicker(keyPrefix + "b_process", process, view, sections, { it.skill }) { skill, acts ->
            val sorted = acts.sortedBy { it.levelReq }
            if (skill != Skill.SMITHING && skill != Skill.CRAFTING) {
                tiles(keyPrefix + "b_proc_" + skill.name, sorted, view, sections, ahead)
                return@skillPicker
            }
            // One more step: the source material, in level order.
            val byMaterial = sorted.groupBy(::materialOf).entries.sortedBy { (_, r) -> r.minOf { it.levelReq } }
            val materialKey = keyPrefix + "b_mat_" + skill.name
            val pickedMaterial = sections.pick(materialKey)?.takeIf { m -> byMaterial.any { it.key == m } }
            grid(materialKey, byMaterial, GROUP_COLUMNS) { (material, recipes), modifier ->
                val ready = recipes.count { GameRules.blocker(view, it) == null }
                GroupButton(
                    listOf("material_${slug(material)}"), material, "$ready/${recipes.size}",
                    pickedMaterial == material, modifier,
                ) { sections.togglePick(materialKey, material) }
            }
            byMaterial.firstOrNull { it.key == pickedMaterial }?.let { (material, recipes) ->
                tiles(materialKey + "_" + slug(material), recipes, view, sections, ahead)
            }
        }
    }

    val build = visible.filter { it.kind == ActivityKind.BUILD }
    if (build.isNotEmpty()) section(keyPrefix + "b_build", "Build", sections, defaultOpen = false) {
        tiles(keyPrefix + "b_build_tiles", build.sortedBy { it.levelReq }, view, sections, ahead)
    }
}

/** Shop buttons; the picked shop's stock follows. */
internal fun LazyListScope.shopButtons(game: GameState, vm: MainViewModel, sections: Sections) {
    val shops = GameRules.shopsHere(game).entries.toList()
    if (shops.isEmpty()) return
    section("b_shops", "Shops", sections, defaultOpen = false) {
        val picked = sections.pick("b_shops")?.let { name -> shops.firstOrNull { it.key.name == name } }
        grid("b_shops", shops, GROUP_COLUMNS) { (shop, tier), modifier ->
            GroupButton(
                listOf("shop_${shop.name.lowercase()}"), shop.displayName, "Tier $tier",
                picked?.key == shop, modifier,
            ) { sections.togglePick("b_shops", shop.name) }
        }
        picked?.let { (shop, tier) ->
            item(key = "b_shop_name") { SectionTitle(shop.displayName) }
            shopStock(game, vm, shop, tier)
        }
    }
}

/** A tile's details: the list layout's row, with Do and Queue. */
@Composable
internal fun ActivityDialog(view: GameState, a: Activity, vm: MainViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GameIcon(iconNames(a), a.name, 32.dp)
                Spacer(Modifier.width(8.dp))
                Text(a.name)
            }
        },
        text = { ActivityRow(view, a, vm) },
    )
}
