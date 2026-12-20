package com.fitquest.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Surface
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitquest.game.ActivityKind
import com.fitquest.game.CombatMath
import com.fitquest.game.CombatStyle
import com.fitquest.game.DefeatOption
import com.fitquest.game.Activity
import com.fitquest.game.EquipSlot
import com.fitquest.game.GameData
import com.fitquest.game.GameRules
import com.fitquest.game.Balance
import com.fitquest.game.GameState
import com.fitquest.game.Hide
import com.fitquest.game.ToolMaterial
import com.fitquest.game.Wood
import com.fitquest.game.QuestState
import com.fitquest.game.Quests
import com.fitquest.game.ShopType
import com.fitquest.game.Skill
import com.fitquest.game.SkillCategory
import com.fitquest.game.Summary
import com.fitquest.game.XpTable
import java.util.Locale

private enum class MainTab(val label: String) { WORLD("World"), ATLAS("Atlas"), SKILLS("Skills"), ITEMS("Items"), QUEUE("Queue") }

@Composable
fun MainScreen(
    vm: MainViewModel,
    onRequestHealthPermissions: () -> Unit,
    onInstallHealthConnect: () -> Unit,
    isDebug: Boolean = false,
) {
    val game by vm.game.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val sections = remember { Sections(mutableStateMapOf(), mutableStateMapOf()) }
    var skillDetail by remember { mutableStateOf<Skill?>(null) }
    var atlasQuery by rememberSaveable { mutableStateOf("") }
    skillDetail?.let { SkillDetailDialog(game, it, onDismiss = { skillDetail = null }) }

    status.welcomeBack?.let { WelcomeBackDialog(it, onDismiss = { vm.dismissWelcomeBack() }) }
    // Button layout: the activity a tile was tapped for, judged here or on arrival (planning ahead).
    sections.pick(OPEN_ACTIVITY)?.let { id ->
        val a = GameData.activities[id]
        val view = if (sections.pick(OPEN_AHEAD) != null) GameRules.planAheadState(game) else game
        if (a != null && view != null) ActivityDialog(view, a, vm, onDismiss = { sections.setPick(OPEN_ACTIVITY, null) })
    }

    val layoutDirection = LocalLayoutDirection.current
    Scaffold(
        topBar = {
            // The app draws edge-to-edge. The tab row doesn't pad for the status bar itself, so the
            // surface fills in behind the clock/battery area and the tabs start below it.
            Surface(color = TabRowDefaults.primaryContainerColor) {
                TabRow(selectedTabIndex = tab, modifier = Modifier.statusBarsPadding()) {
                    MainTab.entries.forEachIndexed { i, t ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t.label) })
                    }
                }
            }
        },
    ) { padding ->
        // Scaffold's padding = tab row height on top, navigation bar (gesture or 3-button) on the
        // bottom, and any side cutouts. Applying it as contentPadding lets the list scroll behind the
        // translucent nav bar while the last items can still scroll up to where they're tappable.
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(layoutDirection) + 16.dp,
                top = padding.calculateTopPadding() + 16.dp,
                end = padding.calculateEndPadding(layoutDirection) + 16.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (status.healthSdkStatus != HealthConnectClient.SDK_AVAILABLE) {
                item { SetupCard("Health Connect is needed to track your activity.", "Get Health Connect", onInstallHealthConnect) }
            } else if (!status.hasPermissions) {
                item { SetupCard("Allow FitQuest to read calories, distance and workouts.", "Grant access", onRequestHealthPermissions) }
            }
            item(key = "status") { StatusCard(game, status.syncing, onSync = { vm.refresh() }, vm, sections, isDebug) }

            when (MainTab.entries[tab]) {
                MainTab.WORLD -> worldTab(game, status, vm, sections, isDebug)
                MainTab.SKILLS -> skillsTab(game, onSkillTapped = { skillDetail = it })
                MainTab.ITEMS -> itemsTab(game, vm)
                MainTab.QUEUE -> queueTab(game, vm)
                MainTab.ATLAS -> atlasTab(game, atlasQuery, onQuery = { atlasQuery = it }, sections)
            }
        }
    }
}

// ============================================================================ World

/** Which World-tab groups are expanded, and which show locked entries too. Survives tab switches. */
internal class Sections(
    private val open: SnapshotStateMap<String, Boolean>,
    private val all: SnapshotStateMap<String, Boolean>,
    /** Button layout: which skill/material/shop button is picked in each group. */
    private val picks: SnapshotStateMap<String, String> = mutableStateMapOf(),
) {
    fun isOpen(key: String, default: Boolean): Boolean = open[key] ?: default
    fun toggle(key: String, default: Boolean) { open[key] = !isOpen(key, default) }
    fun showAll(key: String): Boolean = all[key] ?: false
    fun toggleAll(key: String) { all[key] = !showAll(key) }
    fun pick(key: String): String? = picks[key]
    /** Tapping the picked button again closes it. */
    fun togglePick(key: String, value: String) { if (picks[key] == value) picks.remove(key) else picks[key] = value }
    fun setPick(key: String, value: String?) { if (value == null) picks.remove(key) else picks[key] = value }
}

/** A tappable group header; the group's items are only added while it's open. */
internal fun LazyListScope.section(
    key: String,
    title: String,
    sections: Sections,
    defaultOpen: Boolean,
    indent: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    val open = sections.isOpen(key, defaultOpen)
    item(key = "hdr_$key") {
        Row(
            Modifier.fillMaxWidth().clickable { sections.toggle(key, defaultOpen) }
                .padding(start = indent, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "▾" else "▸", Modifier.width(20.dp), style = MaterialTheme.typography.titleMedium)
            Text(title, style = MaterialTheme.typography.titleSmall)
        }
    }
    if (open) content()
}

private val metalsByPrefix = ToolMaterial.entries.filter { it.isMetal }
private val hidesLongestFirst = Hide.entries.sortedByDescending { it.itemId.length } // tough_leather before leather

/** The source material a recipe is filed under: Bronze, Cedar, Leather, Flax & cloth... */
internal fun materialOf(a: Activity): String {
    val ids = a.outputs.map { it.itemId } + a.inputs.keys // the product names it best; fall back to inputs
    for (id in ids) {
        metalsByPrefix.firstOrNull { id.startsWith(it.idPrefix + "_") }?.let { return it.displayName }
        if (id.startsWith("gold_")) return "Gold"
        hidesLongestFirst.firstOrNull { id == it.itemId || id.startsWith(it.itemId + "_") }?.let { return it.displayName }
        Wood.entries.firstOrNull { id.startsWith(it.id + "_") }?.let { return it.displayName }
    }
    return if (ids.any { it == "flax" || it == "bowstring" || it == "cloth" }) "Flax & cloth" else "Other"
}

/**
 * A group of activities. With filter = true, only what can be done right now is listed
 * (plus builds already under way); a button reveals the rest.
 */
private fun LazyListScope.activityGroup(
    key: String,
    title: String,
    list: List<Activity>,
    game: GameState,
    vm: MainViewModel,
    sections: Sections,
    defaultOpen: Boolean,
    filter: Boolean,
    header: (LazyListScope.() -> Unit)? = null,
    subgroup: ((Activity) -> String)? = null,
) {
    if (list.isEmpty()) return
    val isAvailable = { a: Activity -> GameRules.blocker(game, a) == null || GameRules.projectFor(game, a) != null }
    val available = list.filter(isAvailable)
    val showAll = !filter || sections.showAll(key)
    section(key, "$title (${available.size}/${list.size} available)", sections, defaultOpen) {
        header?.invoke(this)
        val shown = if (showAll) list else available
        if (subgroup == null) {
            items(shown, key = { it.id }) { a -> ActivityRow(game, a, vm) }
        } else {
            // Nested, collapsed-by-default subsections by source material, in level order.
            list.groupBy(subgroup).entries
                .sortedBy { (_, recipes) -> recipes.minOf { it.levelReq } }
                .forEach { (material, all) ->
                    val visible = all.filter { it in shown }
                    if (visible.isEmpty()) return@forEach
                    val ready = all.count(isAvailable)
                    section("${key}_$material", "$material ($ready/${all.size})", sections, defaultOpen = false, indent = 16.dp) {
                        items(visible, key = { it.id }) { a -> ActivityRow(game, a, vm) }
                    }
                }
        }
        if (filter && list.size > available.size) {
            item(key = "all_$key") {
                TextButton(onClick = { sections.toggleAll(key) }) {
                    Text(if (sections.showAll(key)) "Hide unavailable" else "Show all ${list.size}, including locked")
                }
            }
        }
    }
}

/**
 * The activity groups for a place. [view] is the state the rows are judged against: the current
 * state, or the state on arrival when planning ahead. Buttons always act on the real game.
 */
private fun LazyListScope.activitySections(
    game: GameState,
    view: GameState,
    vm: MainViewModel,
    sections: Sections,
    keyPrefix: String,
) {
    if (game.actionButtons) return actionButtonSections(game, view, vm, sections, keyPrefix)
    val visible = GameRules.visibleActivities(view)
    activityGroup(
        keyPrefix + "gather", "Gather", visible.filter { it.kind == ActivityKind.GATHER }, view, vm, sections,
        defaultOpen = true, filter = false,
    )
    activityGroup(
        keyPrefix + "fight", "Fight", visible.filter { it.kind == ActivityKind.COMBAT }, view, vm, sections,
        defaultOpen = false, filter = false,
        header = {
            item(key = keyPrefix + "styles") { StyleChips(game, vm) }
            item(key = keyPrefix + "combat_settings") { CombatSettings(game, vm) }
        },
    )
    visible.filter { it.kind == ActivityKind.PROCESS }
        .groupBy { it.skill }
        .toSortedMap(compareBy<Skill?> { it?.ordinal ?: -1 })
        .forEach { (skill, list) ->
            activityGroup(
                keyPrefix + "proc_${skill?.name}", skill?.displayName ?: "Make", list, view, vm, sections,
                defaultOpen = false, filter = true,
                subgroup = if (skill == Skill.SMITHING || skill == Skill.CRAFTING) ::materialOf else null,
            )
        }
    activityGroup(
        keyPrefix + "build", "Build", visible.filter { it.kind == ActivityKind.BUILD }, view, vm, sections,
        defaultOpen = false, filter = true,
    )
}

/** A shop's coins line and stock, with buy buttons. */
internal fun LazyListScope.shopStock(game: GameState, vm: MainViewModel, shop: ShopType, tier: Int) {
    item(key = "coins_${shop.name}") {
        Text("You have ${formatCoins(game.coins)}", style = MaterialTheme.typography.bodySmall)
    }
    items(GameData.shopStock(shop, tier), key = { "stock_" + shop.name + it.id }) { stock ->
        val canAfford = game.coins >= stock.value
        val room = GameRules.hasRoomFor(game, stock.id)
        ItemRow(stock.name, null, price = "${formatCoins(stock.value.toLong())} each") {
            TextButton(onClick = { vm.buy(shop, stock.id, 1) }, enabled = canAfford && room) { Text("Buy") }
            TextButton(
                onClick = { vm.buy(shop, stock.id, 10) },
                enabled = game.coins >= stock.value * 10L && room,
            ) { Text("×10") }
        }
    }
}

private fun LazyListScope.worldTab(
    game: GameState,
    status: UiStatus,
    vm: MainViewModel,
    sections: Sections,
    isDebug: Boolean,
) {
    game.quest?.let { qs -> item(key = "quest") { QuestCard(game, qs) } }

    if (!game.isTravelling) {
        item(key = "here") {
            Column {
                SectionTitle("At ${game.location.name}")
                val stations = GameRules.stationsHere(game).entries.joinToString { "${it.key.displayName} (q${it.value})" }
                Text(
                    game.location.description + (if (stations.isNotEmpty()) "\nStations: $stations" else "") +
                        (if (game.location.hasBank) "\nBank available" else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (game.selectedActivityId == null) "Calories go to: your lowest skill (auto)" else "Calories go to: your selection",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (game.selectedActivityId != null) TextButton(onClick = { vm.selectActivity(null) }) { Text("Use auto") }
                }
            }
        }
        item(key = "home") { HomeCard(game, vm) }

        activitySections(game, game, vm, sections, keyPrefix = "")

        // ---- shops
        if (game.actionButtons) {
            shopButtons(game, vm, sections)
        } else {
            GameRules.shopsHere(game).forEach { (shop, tier) ->
                section("shop_${shop.name}", "${shop.displayName} (tier $tier)", sections, defaultOpen = false) {
                    shopStock(game, vm, shop, tier)
                }
            }
        }
    }

    // ---- planning ahead: set up the destination's jobs on the move (DESIGN.md 12.1)
    game.travel?.let { trip ->
        val destination = GameData.locations[trip.toId]
        val ahead = GameRules.planAheadState(game)
        item(key = "ahead") {
            Column {
                SectionTitle("When you arrive at ${destination?.name ?: trip.toId}")
                if (ahead == null) {
                    Text(
                        "You haven't been here yet, so you don't know what's there. Queued jobs that can run " +
                            "here will start when you arrive; otherwise calories go to your lowest skill.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    val stations = GameRules.stationsHere(ahead).entries.joinToString { "${it.key.displayName} (q${it.value})" }
                    Text(
                        "Queue jobs or pick an activity now; they start as soon as you arrive." +
                            (if (stations.isNotEmpty()) "\nStations: $stations" else "") +
                            (if (ahead.location.hasBank) "\nBank available" else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val pick = game.selectedActivityId?.let { GameData.activities[it]?.name }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "On arrival, calories go to: " + (GameRules.plan(ahead)?.activity?.name ?: pick ?: "your lowest skill (auto)"),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (game.selectedActivityId != null) TextButton(onClick = { vm.selectActivity(null) }) { Text("Use auto") }
                    }
                }
            }
        }
        if (ahead != null) activitySections(game, ahead, vm, sections, keyPrefix = "ahead_")
    }

    game.move?.let { move ->
        item(key = "move") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Moving home to ${GameData.locations[move.toTownId]?.name}")
                    Text(
                        "Your home is rebuilt there when you arrive. Until then nothing else can be done.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { vm.cancelMove() }) { Text("Cancel move (refund ${formatCoins(move.fee)})") }
                }
            }
        }
    }

    if (game.isTravelling && status.cardioSessions.isNotEmpty()) {
        section("cardio", "Logged cardio: apply to travel (${status.cardioSessions.size})", sections, defaultOpen = true) {
            items(status.cardioSessions, key = { it.id }) { session ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(session.title)
                            Text("${session.minutes.toInt()} min → ${formatDistance(session.travelMeters)}", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { vm.applyCardio(session) }) { Text("Apply") }
                    }
                }
            }
        }
    }

    // ---- travel: routes from here (or, mid-trip, from where the trip started)
    val options = GameRules.travelOptions(game)
    val origin = game.travel?.originId ?: game.locationId
    val title = if (game.isTravelling) "Change course (routes from ${GameData.locations[origin]?.name})" else "Travel"
    section("travel", "$title · ${options.count { it.blocker == null }}/${options.size} open", sections, defaultOpen = true) {
        item(key = "travel_hint") {
            Text(
                "Agility ${game.levelOf(Skill.AGILITY)}: routes up to ${GameRules.maxRouteCost(game).toInt()} road-hexes " +
                    "(${formatDistance(GameRules.maxRouteCost(game) * Balance.METERS_PER_ROAD_HEX * game.devTravelScale)})",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        items(options, key = { "dest_" + it.locationId }) { opt ->
            val loc = GameData.locations[opt.locationId] ?: return@items
            val enabled = opt.blocker == null && !opt.isCurrentDestination
            Card(Modifier.fillMaxWidth().clickable(enabled = enabled) { vm.travelTo(loc.id) }) {
                Column(Modifier.padding(12.dp)) {
                    val tag = when {
                        opt.isCurrentDestination -> "  (heading here)"
                        game.isTravelling && opt.locationId == origin -> "  (turn back)"
                        opt.locationId !in game.discovered -> "  · unexplored"
                        else -> ""
                    }
                    Text(loc.name + tag)
                    Text(
                        listOfNotNull(
                            formatDistance(opt.meters),
                            opt.route?.summary?.let { "route $it" },
                            opt.blocker,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (opt.blocker != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (status.recentEvents.isNotEmpty()) {
        section("recent", "Recent", sections, defaultOpen = true) {
            items(status.recentEvents) { Text(it.title, style = MaterialTheme.typography.bodySmall) }
        }
    }
    status.error?.let { item(key = "error") { Text("Sync error: $it", color = MaterialTheme.colorScheme.error) } }

    // ---- settings
    section("settings", "Settings", sections, defaultOpen = false) {
        item(key = "set_actions") {
            Column {
                Text("Show activities as", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!game.actionButtons, { vm.setActionButtons(false) }, { Text("Lists") })
                    FilterChip(game.actionButtons, { vm.setActionButtons(true) }, { Text("Buttons") })
                }
            }
        }
    }

    // ---- developer options (debug builds only)
    if (isDebug) {
        section("dev", "Developer options", sections, defaultOpen = false) {
            item(key = "dev_travel") {
                Column {
                    Text("Travel distance (applies to the current trip too)", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1.0 to "100%", 0.1 to "10%", 0.01 to "1%").forEach { (scale, label) ->
                            FilterChip(
                                selected = game.devTravelScale == scale,
                                onClick = { vm.setDevTravelScale(scale) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
            item(key = "dev_atlas") {
                Column {
                    Text("Atlas routes through unexplored places", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(game.devAtlasShowUnknown, { vm.setDevAtlasShowUnknown(true) }, { Text("Show as ???") })
                        FilterChip(!game.devAtlasShowUnknown, { vm.setDevAtlasShowUnknown(false) }, { Text("Avoid them") })
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActivityRow(game: GameState, a: com.fitquest.game.Activity, vm: MainViewModel) {
    val blocker = GameRules.blocker(game, a)
    val selected = game.selectedActivityId == a.id
    val skill = GameRules.trainedSkill(game, a)
    val enemy = GameData.enemies[a.id]
    val building = a.buildingId?.let { GameData.buildings[it] }
    val project = GameRules.projectFor(game, a)
    val detail = buildString {
        if (enemy != null) append("Level ${enemy.combatLevel} enemy · trains ${skill.displayName}")
        else append("${skill.displayName} ${a.levelReq}")
        if (building != null) {
            val mats = if (a.repair) GameRules.repairMaterials(building) else building.materials
            if (project != null) append(" · ${(project.fraction * 100).toInt()}% built")
            else append(" · needs " + mats.entries.joinToString { "${it.value} ${GameData.itemName(it.key)}" })
            if (!a.repair) append(" · ${GameRules.footprint(game, building)} space")
        }
        if (a.inputs.isNotEmpty()) append(" · uses " + a.inputs.entries.joinToString { "${it.value} ${GameData.itemName(it.key)}" })
        if (a.kind == ActivityKind.PROCESS && GameRules.usesCampfire(game, a) && blocker == null) append(" · campfire")
        if (blocker == null) {
            val fail = GameRules.failChance(game, a)
            // Gathering failures name what you get instead ("20% carp").
            val label = if (a.kind == ActivityKind.GATHER) a.failOutputs.firstOrNull()?.let { GameData.itemName(it.itemId).lowercase() } else "fail"
            if (fail > 0.0 && label != null) append(" · ${(fail * 100).toInt()}% $label")
        }
        blocker?.let { append(" · $it") }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(a.name + if (selected) "  ✓" else "")
            Text(detail, style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { vm.selectActivity(a.id) }, enabled = blocker == null && !selected) { Text("Do") }
                if (a.kind == ActivityKind.BUILD) {
                    TextButton(onClick = { vm.enqueue(a.id, 1) }) { Text("Queue") }
                } else {
                    var qty by rememberSaveable(a.id) { mutableIntStateOf(1) }
                    QuantityStepper(qty, onChange = { qty = it })
                    TextButton(onClick = { vm.enqueue(a.id, qty.toLong()) }) { Text("Queue") }
                    TextButton(onClick = { vm.enqueue(a.id, null) }) {
                        Text(if (a.kind == ActivityKind.PROCESS) "All" else "∞")
                    }
                }
            }
        }
    }
}

@Composable
internal fun StyleChips(game: GameState, vm: MainViewModel) {
    val ranged = GameRules.equippedGear(game, EquipSlot.WEAPON)?.ranged == true
    val current = GameRules.currentStyle(game)
    Column {
        Text(if (ranged) "Ranged style" else "Melee style", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CombatStyle.entries.filter { it.ranged == ranged }.forEach { style ->
                FilterChip(
                    selected = current == style,
                    onClick = { vm.setCombatStyle(style) },
                    label = { Text("${style.displayName} (${style.trains.displayName})") },
                )
            }
        }
    }
}

@Composable
private fun QuestCard(game: GameState, qs: QuestState) {
    val quest = Quests.all[qs.questId] ?: return
    val step = quest.steps.getOrNull(qs.stepIndex) ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("Quest: ${quest.name}", style = MaterialTheme.typography.titleSmall)
            Text(quest.description, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
            if (quest.steps.size > 1) {
                Text("Step ${qs.stepIndex + 1} of ${quest.steps.size}", style = MaterialTheme.typography.labelSmall)
            }
            Text("→ " + Quests.progressText(game, step, qs.counters))
            val r = quest.reward
            val rewards = buildList {
                if (r.coins > 0) add(formatCoins(r.coins))
                r.items.forEach { (id, qty) -> add("$qty ${GameData.itemName(id)}") }
                r.xp.forEach { (skill, xp) -> add("${xp.toInt()} ${skill.displayName} xp") }
            }
            if (rewards.isNotEmpty()) {
                Text("Reward: " + rewards.joinToString(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun HomeCard(game: GameState, vm: MainViewModel) {
    val home = game.home
    val here = game.locationId
    val facilities = game.facilities[here].orEmpty()
    if (!game.location.isTown && facilities.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            when {
                // ---- wild: local facilities
                !game.location.isTown -> {
                    Text("Your facilities here (${GameRules.usedUnits(game, here)}/${GameRules.capacityAt(game, here)} space)")
                    facilities.forEach { StructureRow(game, it, vm) }
                }
                // ---- town without a home anywhere
                home == null -> {
                    Text("Buy a home lot here for ${formatCoins(GameRules.lotPrice(here))}")
                    Text(
                        "Your home is your respawn point and holds storage, workshops and more.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val blocker = GameRules.lotBlocker(game)
                    TextButton(onClick = { vm.buyLot() }, enabled = blocker == null) { Text(blocker ?: "Buy lot") }
                }
                // ---- your home town
                home.townId == here -> {
                    Text(
                        "Your home (${GameRules.usedUnits(game, GameData.HOME)}/${GameRules.capacityAt(game, GameData.HOME)} space)" +
                            if (!home.hasHouse) " · build the house to move in" else " · respawn point",
                    )
                    home.structures.forEach { StructureRow(game, it, vm) }
                    if (home.hasHouse) {
                        Text("Move home", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                        GameData.locations.values.filter { it.isTown && it.id != here }.forEach { town ->
                            val blocker = GameRules.moveBlocker(game, town.id)
                            TextButton(onClick = { vm.startMove(town.id) }, enabled = blocker == null) {
                                Text("${town.name}: ${formatCoins(GameRules.lotPrice(town.id))}" + (blocker?.let { " · $it" } ?: ""))
                            }
                        }
                    }
                }
                else -> Text(
                    "Your home is in ${GameData.locations[home.townId]?.name}. Start a move from there.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun StructureRow(game: GameState, st: com.fitquest.game.Structure, vm: MainViewModel) {
    val state = when {
        st.isRuined -> "ruined"
        st.isWeakened -> "weakened"
        else -> "ok"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(st.def.name)
            Text("Condition ${(st.condition * 100).toInt()}% ($state)", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { vm.demolish(st.buildingId) }) { Text("Tear down") }
    }
}

@Composable
internal fun CombatSettings(game: GameState, vm: MainViewModel) {
    val ranged = GameRules.equippedGear(game, EquipSlot.WEAPON)?.ranged == true
    val stats = CombatMath.playerStats(game, if (ranged) CombatMath.bestAmmo(game.inventory) else null)
    Column {
        Text(
            "Hit ${stats.minHit}–${stats.maxHit} · every ${"%.1f".format(Locale.US, stats.interval)}s · armor ${stats.armor.toInt()}" +
                if (ranged) " · arrows: ${CombatMath.bestAmmo(game.inventory)?.let { GameData.itemName(it.itemId) } ?: "none"}" else "",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Auto-eat below", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.25, 0.5, 0.75).forEach { f ->
                FilterChip(
                    selected = game.autoEatThreshold == f,
                    onClick = { vm.setAutoEatThreshold(f) },
                    label = { Text("${(f * 100).toInt()}%") },
                )
            }
        }
        Text("If defeated", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DefeatOption.entries.forEach { option ->
                FilterChip(
                    selected = game.defeatOption == option,
                    onClick = { vm.setDefeatOption(option) },
                    label = { Text(option.displayName) },
                )
            }
        }
    }
}

// ============================================================================ Skills

private fun LazyListScope.skillsTab(game: GameState, onSkillTapped: (Skill) -> Unit) {
    // 18 skills = 3 categories x 6, so each category gets a column: combat | gathering | processing.
    val columns = SkillCategory.entries.map { cat -> Skill.entries.filter { it.category == cat } }
    item(key = "skill_headers") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkillCategory.entries.forEach {
                Text(it.displayName, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
        }
    }
    items(columns.maxOf { it.size }, key = { "skill_row_$it" }) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            columns.forEach { col ->
                val skill = col.getOrNull(row)
                if (skill != null) SkillTile(game, skill, Modifier.weight(1f)) { onSkillTapped(skill) }
                else Spacer(Modifier.weight(1f))
            }
        }
    }
    item(key = "skill_totals") {
        val totalXp = Skill.entries.sumOf { game.xpOf(it) }.toLong()
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Total level ${GameRules.totalLevel(game)}", style = MaterialTheme.typography.titleSmall)
                Text(
                    "%,d total xp · %d queue slots".format(Locale.US, totalXp, GameRules.queueSlots(game)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** Looks up a skill_<name> drawable (res/drawable-nodpi) by name, so icons can be dropped in without code changes. */
@Composable
private fun skillIconId(skill: Skill): Int {
    val context = LocalContext.current
    return remember(skill) {
        @Suppress("DiscouragedApi") // name lookup is deliberate: missing icons fall back to initials
        context.resources.getIdentifier("skill_${skill.name.lowercase()}", "drawable", context.packageName)
    }
}

@Composable
private fun SkillIcon(skill: Skill, size: Dp = 32.dp) {
    val id = skillIconId(skill)
    if (id != 0) {
        Image(painterResource(id), contentDescription = skill.displayName, modifier = Modifier.size(size))
    } else {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(size)) {
            Box(contentAlignment = Alignment.Center) {
                Text(skill.displayName.take(2), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun SkillTile(game: GameState, skill: Skill, modifier: Modifier, onClick: () -> Unit) {
    val xp = game.xpOf(skill)
    Card(modifier.clickable(onClick = onClick)) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkillIcon(skill)
                Text(
                    "${XpTable.levelForXp(xp)}",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.End,
                )
            }
            LinearProgressIndicator(
                progress = { XpTable.progressInLevel(xp) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
            Text(compactXp(xp), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

/** 2,411 / 48.2k / 1.30M: keeps XP readable in a narrow tile. */
private fun compactXp(xp: Double): String = when {
    xp >= 1_000_000 -> String.format(Locale.US, "%.2fM xp", xp / 1_000_000)
    xp >= 100_000 -> String.format(Locale.US, "%.1fk xp", xp / 1_000)
    else -> "%,d xp".format(Locale.US, xp.toLong())
}

@Composable
private fun SkillDetailDialog(game: GameState, skill: Skill, onDismiss: () -> Unit) {
    val xp = game.xpOf(skill)
    val level = XpTable.levelForXp(xp)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        icon = { SkillIcon(skill, 48.dp) },
        title = { Text("${skill.displayName} · level $level") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("%,d xp".format(Locale.US, xp.toLong()))
                if (level < XpTable.MAX_LEVEL) {
                    val next = XpTable.xpForLevel(level + 1)
                    LinearProgressIndicator(progress = { XpTable.progressInLevel(xp) }, modifier = Modifier.fillMaxWidth())
                    Text("%,d xp to level %d".format(Locale.US, (next - xp).toLong().coerceAtLeast(0), level + 1))
                    Text("Level 99 at %,d xp".format(Locale.US, XpTable.xpForLevel(XpTable.MAX_LEVEL)), style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Maxed!")
                }
                Text(skillBlurb(skill), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        },
    )
}

private fun skillBlurb(skill: Skill): String = when (skill) {
    Skill.ATTACK -> "Melee accuracy and minimum damage. Trained with the Light style."
    Skill.STRENGTH -> "Max damage (melee and ranged) and armor penetration. Trained with the Heavy style."
    Skill.DEFENSE -> "Reduces damage taken. Trained with the Defensive style."
    Skill.RANGED -> "Ranged accuracy and minimum damage. Trained with any ranged style."
    Skill.HEALTH -> "Max HP. Grows from Strength XP, Agility XP and damage taken."
    Skill.AGILITY -> "Attack speed and dodging. Only trained by travelling."
    Skill.MINING -> "Ores, coal, stone and gold."
    Skill.WOODCUTTING -> "Logs for planks, bows and campfires."
    Skill.FISHING -> "Raw fish for Cooking."
    Skill.HUNTING -> "Meat, furs, hides and feathers."
    Skill.FORAGING -> "Flax, clay and alchemy herbs."
    Skill.FARMING -> "Not yet available."
    Skill.COOKING -> "Turns raw food into healing food. Can burn."
    Skill.SMITHING -> "Bars, tools, weapons, armor, arrowheads and nails."
    Skill.CRAFTING -> "Bows, leather, planks, cloth and wooden tools."
    Skill.ALCHEMY -> "Potions and tanning oil."
    Skill.ENCHANTING -> "Not yet available."
    Skill.CONSTRUCTION -> "Your home, its wings, and facilities outside towns."
}

// ============================================================================ Atlas

private fun LazyListScope.atlasTab(game: GameState, query: String, onQuery: (String) -> Unit, sections: Sections) {
    val entries = GameRules.atlas(game, query)
    item(key = "atlas_search") {
        Column {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search places, resources, shops…") },
            )
            Text(
                "${game.discovered.size} visited · ${GameRules.knownLocations(game).size} known but unexplored. " +
                    "Routes respect your Agility; travel is still one route at a time.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    if (entries.isEmpty()) item(key = "atlas_empty") { Text("No matches among places you know.") }
    items(entries, key = { "atlas_" + it.locationId }) { e -> AtlasRow(game, e, sections) }
}

@Composable
private fun AtlasRow(game: GameState, e: GameRules.AtlasEntry, sections: Sections) {
    val loc = GameData.locations[e.locationId] ?: return
    val open = sections.isOpen("atlas_${e.locationId}", false)
    val here = e.path?.size == 1
    Card(Modifier.fillMaxWidth().clickable { sections.toggle("atlas_${e.locationId}", false) }) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(loc.name + if (!e.discovered) "  · unexplored" else "", Modifier.weight(1f))
                Text(
                    when {
                        here -> "you are here"
                        e.meters != null -> formatDistance(e.meters)
                        else -> "no route yet"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (e.discovered && e.amenities.isNotEmpty()) {
                Text(e.amenities.joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = if (open) 10 else 1)
            }
            if (open) {
                val path = e.path
                if (path != null && path.size > 1) {
                    // Undiscovered stops along the way show as ??? (or are avoided, per the dev toggle).
                    Text(
                        "Route: " + path.joinToString(" → ") { id ->
                            if (id in game.discovered || id == e.locationId) GameData.locations[id]?.name ?: id else "???"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else if (path == null) {
                    Text(
                        "No route at your Agility level" + if (!game.devAtlasShowUnknown) " through places you've explored." else ".",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (e.discovered) {
                    Text(
                        if (e.resources.isEmpty()) "Nothing to gather or fight here." else "Resources: " + e.resources.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Text("Visit to learn what's here.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

// ============================================================================ Items

private fun LazyListScope.itemsTab(game: GameState, vm: MainViewModel) {
    val atBank = GameRules.canUseBank(game)

    item { Text("Coins: ${formatCoins(game.coins)}", style = MaterialTheme.typography.titleSmall) }
    item { SectionTitle("Equipped") }
    items(EquipSlot.entries, key = { "eq_" + it.name }) { slot ->
        Text("${slot.displayName.replaceFirstChar { it.uppercase() }}: ${game.equipped[slot]?.let(GameData::itemName) ?: "nothing"}")
    }

    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Inventory (${game.inventory.size}/${GameRules.inventorySlots(game)} slots)", Modifier.weight(1f))
            if (atBank && game.inventory.isNotEmpty()) TextButton(onClick = { vm.depositAll() }) { Text("Deposit all") }
        }
    }
    if (game.inventory.isEmpty()) item { Text("Empty.", style = MaterialTheme.typography.bodySmall) }
    items(game.inventory.entries.sortedBy { GameData.itemName(it.key) }, key = { "inv_" + it.key }) { (id, qty) ->
        val item = GameData.items[id]
        val sellFor = item?.takeIf { GameRules.canSell(game, id) }?.let { GameData.sellPrice(it) }
        val note = listOfNotNull(GameData.potions[id]?.summary, sellFor?.let { "sells ${formatCoins(it)}" })
            .joinToString(" · ").ifEmpty { null }
        ItemRow(GameData.itemName(id), qty, price = note) {
            if (GameRules.canEquip(game, id)) TextButton(onClick = { vm.equip(id) }) { Text("Equip") }
            if (id in GameData.potions) TextButton(onClick = { vm.drink(id) }) { Text("Drink") }
            if (atBank) TextButton(onClick = { vm.deposit(id) }) { Text("Deposit") }
            if (sellFor != null) TextButton(onClick = { vm.sell(id) }) { Text("Sell all") }
            if (!atBank && !game.isTravelling) TextButton(onClick = { vm.dropItem(id) }) { Text("Drop") }
        }
    }

    val groundHere = game.ground.filter { it.locationId == game.locationId && !game.isTravelling }
    if (groundHere.isNotEmpty()) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("On the ground here", Modifier.weight(1f))
                TextButton(onClick = { vm.pickUpGround() }) { Text("Pick up") }
            }
        }
        items(groundHere, key = { "gnd_" + it.itemId }) { g ->
            ItemRow(GameData.itemName(g.itemId), g.quantity) {
                Text(timeLeft(g.expiresAtEpochMs), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val groundElsewhere = game.ground.filter { it.locationId != game.locationId || game.isTravelling }
    if (groundElsewhere.isNotEmpty()) {
        item { SectionTitle("Dropped elsewhere") }
        items(groundElsewhere, key = { "gnd_" + it.locationId + it.itemId }) { g ->
            ItemRow(GameData.itemName(g.itemId), g.quantity) {
                Text("${GameData.locations[g.locationId]?.name} · ${timeLeft(g.expiresAtEpochMs)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    item { SectionTitle(if (atBank) "Bank" else "Bank (visit a town with a bank)") }
    if (game.bank.isEmpty()) item { Text("Empty.", style = MaterialTheme.typography.bodySmall) }
    items(game.bank.entries.sortedBy { GameData.itemName(it.key) }, key = { "bank_" + it.key }) { (id, qty) ->
        ItemRow(GameData.itemName(id), qty) {
            if (atBank) TextButton(onClick = { vm.withdraw(id) }, enabled = GameRules.hasRoomFor(game, id)) { Text("Withdraw") }
        }
    }
}

@Composable
internal fun ItemRow(name: String, qty: Long?, price: String? = null, actions: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (qty != null) "$name × ${"%,d".format(Locale.US, qty)}" else name)
            price?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        actions()
    }
}

// ============================================================================ Queue

private fun LazyListScope.queueTab(game: GameState, vm: MainViewModel) {
    // While travelling to a visited place, judge jobs by the destination (DESIGN.md 12.1).
    val ahead = GameRules.planAheadState(game)
    val judge = ahead ?: game
    val current = GameRules.plan(judge)
    val arrivingAt = game.travel?.let { GameData.locations[it.toId]?.name }
    item {
        Text(
            "Jobs ${game.queue.size}/${GameRules.queueSlots(game)}. Add jobs from the World tab. " +
                "Jobs that can't run here are skipped until they can." +
                (if (ahead != null) " Showing how they'll run when you reach $arrivingAt." else ""),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (game.queue.isEmpty()) item { Text("Queue is empty: calories go to your selection or auto.") }
    itemsIndexed(game.queue) { i, job ->
        val a = GameData.activities[job.activityId]
        val running = current?.jobIndex == i
        val blocker = a?.let { GameRules.blocker(judge, it) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("${i + 1}. ${a?.name ?: job.activityId}" + if (running) (if (ahead != null) "  (first on arrival)" else "  (running)") else "")
                Text(
                    (job.target?.let { "${job.done} / $it" } ?: "${job.done} done · until it can't") +
                        (if (!running && blocker != null) " · skipped: $blocker" else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val target = job.target
                    if (target != null) {
                        QuantityStepper(
                            target.toInt(),
                            onChange = { vm.setJobTarget(i, it.toLong()) },
                            min = (job.done + 1).toInt(),
                        )
                        TextButton(onClick = { vm.setJobTarget(i, null) }) { Text("∞") }
                    } else {
                        TextButton(onClick = { vm.setJobTarget(i, job.done + 1) }) { Text("Set amount") }
                    }
                    TextButton(onClick = { vm.moveJobUp(i) }, enabled = i > 0) { Text("Up") }
                    TextButton(onClick = { vm.removeJob(i) }) { Text("Remove") }
                }
            }
        }
    }
}

// ============================================================================ shared

/** − n + stepper. Tap to change by 1; long-press to change by 10. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuantityStepper(value: Int, onChange: (Int) -> Unit, min: Int = 1) {
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        AmountDialog(value, min, onDismiss = { editing = false }, onConfirm = { onChange(it); editing = false })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "−",
            Modifier
                .combinedClickable(
                    enabled = value > min,
                    onClick = { onChange((value - 1).coerceAtLeast(min)) },
                    onLongClick = { onChange((value - 10).coerceAtLeast(min)) },
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.titleMedium,
            color = if (value > min) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
        Text(
            "$value",
            Modifier.width(44.dp).clickable { editing = true }.padding(vertical = 6.dp), // tap to type an amount
            style = MaterialTheme.typography.titleSmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            "+",
            Modifier
                .combinedClickable(
                    onClick = { onChange(value + 1) },
                    onLongClick = { onChange(value + 10) },
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Type an exact amount. Digits only; values below [min] are raised to it. */
@Composable
private fun AmountDialog(value: Int, min: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var text by remember { mutableStateOf(value.toString()) }
    val parsed = text.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Amount") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { new -> text = new.filter { it.isDigit() }.take(6) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { if (min > 1) Text("At least $min") },
            )
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let { onConfirm(it.coerceAtLeast(min)) } }, enabled = parsed != null) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Collapsible list of the last few action outcomes, newest first. */
@Composable
private fun ResultsLog(game: GameState, sections: Sections) {
    val results = game.recentResults
    if (results.isEmpty()) return
    val ok = results.count { it.ok }
    val open = sections.isOpen("results", false)
    Row(
        Modifier.fillMaxWidth().clickable { sections.toggle("results", false) }.padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (open) "▾" else "▸", Modifier.width(20.dp))
        Text(
            "Last ${results.size} results: $ok succeeded, ${results.size - ok} failed",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (open) {
        results.asReversed().forEach { r ->
            val name = GameData.activities[r.activityId]?.name ?: r.activityId
            val items = r.items.entries.joinToString { (id, q) -> if (q == 1L) GameData.itemName(id) else "${GameData.itemName(id)} ×$q" }
            Text(
                (if (r.ok) "✓ " else "✗ ") + name + if (items.isNotEmpty()) " → $items" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (r.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun StatusCard(
    game: GameState,
    syncing: Boolean,
    onSync: () -> Unit,
    vm: MainViewModel,
    sections: Sections,
    isDebug: Boolean,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            val travel = game.travel
            if (travel != null) {
                Text("Travelling to ${GameData.locations.getValue(travel.toId).name}", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(progress = { travel.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Text(
                    "${formatDistance(travel.remainingMeters)} to go · calories train Agility on the way",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text("At ${game.location.name}", style = MaterialTheme.typography.titleMedium)
                val plan = GameRules.plan(game)
                Text(
                    plan?.let {
                        val source = if (it.jobIndex != null) "queue" else if (game.selectedActivityId == it.activity.id) "selected" else "auto"
                        "Doing: ${it.activity.name} (${GameRules.trainedSkill(game, it.activity).displayName}, $source)"
                    } ?: "Nothing to do here at your level.",
                    style = MaterialTheme.typography.bodySmall,
                )
                plan?.jobIndex?.let { i ->
                    val job = game.queue[i]
                    Text(
                        "Job: ${job.done}${job.target?.let { " / $it" } ?: " done (until it can't)"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                GameRules.currentProgress(game)?.let { p ->
                    LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    Text(p.label, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (isDebug && (game.isTravelling || GameRules.plan(game) != null)) {
                OutlinedButton(onClick = { vm.devFinishCurrent() }, modifier = Modifier.padding(top = 6.dp)) {
                    Text(if (game.isTravelling) "Dev: arrive now" else "Dev: finish this action now")
                }
            }
            ResultsLog(game, sections)
            Text(
                "HP ${game.currentHp.toInt()} / ${game.maxHp}" + if (game.recovering) " · recovering" else "",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
            LinearProgressIndicator(
                progress = { (game.currentHp / game.maxHp).toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
            game.buffs.forEach { buff ->
                Text(
                    "${GameData.itemName(buff.potionId)}: ${buff.effect?.summary?.substringBefore(" for ") ?: ""} · ${buff.effortLeft.toInt()} effort left",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onSync, enabled = !syncing) { Text(if (syncing) "Syncing…" else "Sync now") }
        }
    }
}

@Composable
private fun WelcomeBackDialog(s: Summary, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Nice") } },
        title = { Text("Welcome back") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (s.totalKcal > 0) Text("Burned ${s.totalKcal.toInt()} kcal (${s.activeKcal.toInt()} active)")
                if (s.distanceM > 0) Text("Moved ${formatDistance(s.distanceM)}")
                s.arrivals.forEach { Text("Arrived at ${GameData.locations[it]?.name ?: it}") }
                if (s.xp.isNotEmpty()) {
                    Text("Experience", style = MaterialTheme.typography.labelLarge)
                    s.xp.entries.sortedByDescending { it.value }.forEach { (skill, xp) ->
                        val lvl = s.levelsReached[skill]?.let { " → level $it" } ?: ""
                        Text("${skill.displayName}: +${"%,d".format(Locale.US, xp.toLong())} xp$lvl")
                    }
                }
                if (s.items.isNotEmpty()) {
                    Text("Items", style = MaterialTheme.typography.labelLarge)
                    s.items.forEach { (id, qty) ->
                        val dropped = s.groundItems[id]?.let { " ($it on the ground)" } ?: ""
                        Text("${GameData.itemName(id)} × $qty$dropped")
                    }
                }
            }
        },
    )
}

@Composable
private fun SetupCard(message: String, action: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(message)
            OutlinedButton(onClick = onClick, modifier = Modifier.padding(top = 8.dp)) { Text(action) }
        }
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = modifier.padding(top = 8.dp))
}

internal fun formatCoins(coins: Long): String = "%,d coins".format(Locale.US, coins)

private fun timeLeft(expiresAt: Long): String {
    val mins = ((expiresAt - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)
    return if (mins >= 60) "${mins / 60}h left" else "${mins}m left"
}

private fun formatDistance(meters: Double): String {
    val miles = meters / 1609.344
    return if (miles >= 0.1) String.format(Locale.US, "%.2f mi", miles) else "${meters.toInt()} m"
}
