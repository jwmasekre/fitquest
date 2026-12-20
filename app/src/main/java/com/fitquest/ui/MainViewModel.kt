package com.fitquest.ui

import android.app.Application
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fitquest.data.GameStateSerializer
import com.fitquest.data.gameStore
import com.fitquest.game.Balance
import com.fitquest.game.CombatStyle
import com.fitquest.game.DefeatOption
import com.fitquest.game.GameEngine
import com.fitquest.game.GameEvent
import com.fitquest.game.GameState
import com.fitquest.game.ShopType
import com.fitquest.game.Summary
import com.fitquest.health.CardioSession
import com.fitquest.health.HealthRepository
import com.fitquest.sync.SyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

data class UiStatus(
    val healthSdkStatus: Int = HealthConnectClient.SDK_UNAVAILABLE,
    val hasPermissions: Boolean = false,
    val syncing: Boolean = false,
    val recentEvents: List<GameEvent> = emptyList(),
    val cardioSessions: List<CardioSession> = emptyList(),
    val welcomeBack: Summary? = null,
    val error: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = app.gameStore
    private val syncManager = SyncManager(app)
    private val engine = GameEngine()
    val health = HealthRepository(app)

    val game: StateFlow<GameState> =
        store.data.stateIn(viewModelScope, SharingStarted.Eagerly, GameStateSerializer.defaultValue)

    private val _status = MutableStateFlow(UiStatus())
    val status: StateFlow<UiStatus> = _status.asStateFlow()

    /** Called on resume and after permission changes: sync, then show the welcome-back summary if due. */
    fun refresh() = viewModelScope.launch {
        val sdk = health.sdkStatus()
        val granted = runCatching { health.hasCorePermissions() }.getOrDefault(false)
        _status.update { it.copy(healthSdkStatus = sdk, hasPermissions = granted, syncing = granted, error = null) }
        var events: List<GameEvent> = emptyList()
        var sessions: List<CardioSession> = _status.value.cardioSessions
        var error: String? = null
        if (granted) {
            try {
                events = syncManager.sync()
                sessions = loadClaimableCardio()
            } catch (e: Exception) {
                error = e.message
            }
        }
        var summary: Summary? = null
        store.updateData { state ->
            val (opened, shown) = engine.openApp(state, System.currentTimeMillis())
            summary = shown
            opened
        }
        _status.update {
            it.copy(
                syncing = false,
                recentEvents = (events.filter { e -> e !is GameEvent.ItemsGained || e.notify } + it.recentEvents).take(30),
                cardioSessions = sessions,
                welcomeBack = summary ?: it.welcomeBack,
                error = error,
            )
        }
    }

    fun dismissWelcomeBack() = _status.update { it.copy(welcomeBack = null) }

    // ---- world
    fun travelTo(locationId: String) = edit { engine.startTravel(it, locationId) }
    fun selectActivity(activityId: String?) = edit { engine.selectActivity(it, activityId) }
    fun setCombatStyle(style: CombatStyle) = edit { engine.setCombatStyle(it, style) }
    fun setDevTravelScale(scale: Double) = edit { engine.setDevTravelScale(it, scale) }
    fun setDevAtlasShowUnknown(show: Boolean) = edit { engine.setDevAtlasShowUnknown(it, show) }
    fun setActionButtons(on: Boolean) = edit { engine.setActionButtons(it, on) }
    fun setDefeatOption(option: DefeatOption) = edit { engine.setDefeatOption(it, option) }
    fun setAutoEatThreshold(fraction: Double) = edit { engine.setAutoEatThreshold(it, fraction) }

    // ---- queue
    fun enqueue(activityId: String, target: Long?) = edit { engine.enqueue(it, activityId, target) }
    fun removeJob(index: Int) = edit { engine.removeJob(it, index) }
    fun moveJobUp(index: Int) = edit { engine.moveJobUp(it, index) }
    fun setJobTarget(index: Int, target: Long?) = edit { engine.setJobTarget(it, index, target) }

    /** Debug builds: finish the current action/kill/build/trip immediately. */
    fun devFinishCurrent() = viewModelScope.launch {
        var events: List<GameEvent> = emptyList()
        store.updateData { state ->
            engine.devFinishCurrent(state, System.currentTimeMillis()).also { events = it.events }.state
        }
        if (events.isNotEmpty()) {
            _status.update { s ->
                s.copy(recentEvents = (events.filter { e -> e !is GameEvent.ItemsGained || e.notify } + s.recentEvents).take(30))
            }
        }
    }

    // ---- items
    fun equip(itemId: String) = edit { engine.equip(it, itemId, System.currentTimeMillis()) }
    fun drink(itemId: String) = edit { engine.drink(it, itemId) }
    fun deposit(itemId: String) = edit { engine.deposit(it, itemId) }
    fun depositAll() = edit { engine.depositAll(it) }
    fun withdraw(itemId: String) = edit { engine.withdraw(it, itemId) }
    fun pickUpGround() = edit { engine.pickUpGround(it, System.currentTimeMillis()) }
    fun dropItem(itemId: String) = edit { engine.dropItem(it, itemId, null, System.currentTimeMillis()) }
    fun buy(shop: ShopType, itemId: String, quantity: Long) = edit { engine.buy(it, shop, itemId, quantity) }
    fun sell(itemId: String) = edit { engine.sell(it, itemId) }

    // ---- construction
    fun buyLot() = edit { engine.buyLot(it) }
    fun startMove(townId: String) = edit { engine.startMove(it, townId) }
    fun cancelMove() = edit { engine.cancelMove(it) }
    fun demolish(buildingId: String) = edit { engine.demolish(it, buildingId, System.currentTimeMillis()) }

    fun applyCardio(session: CardioSession) = viewModelScope.launch {
        var events: List<GameEvent> = emptyList()
        store.updateData { state ->
            engine.applyCardioToTravel(state, session.id, session.travelMeters).also { events = it.events }.state
        }
        _status.update { s ->
            s.copy(
                recentEvents = (events + s.recentEvents).take(30),
                cardioSessions = s.cardioSessions.filterNot { it.id == session.id },
            )
        }
    }

    /** Apply a player action, then let quests react (e.g. "deposit something", "queue two jobs"). */
    private fun edit(transform: (GameState) -> GameState) = viewModelScope.launch {
        var events: List<GameEvent> = emptyList()
        store.updateData { state ->
            engine.progressQuests(transform(state), emptyList(), System.currentTimeMillis())
                .also { events = it.events }.state
        }
        if (events.isNotEmpty()) _status.update { it.copy(recentEvents = (events + it.recentEvents).take(30)) }
    }

    private suspend fun loadClaimableCardio(): List<CardioSession> {
        val now = Instant.now()
        val applied = game.value.appliedSessionIds
        return runCatching {
            health.readStationaryCardio(now - Duration.ofDays(Balance.CARDIO_CLAIM_WINDOW_DAYS), now)
        }.getOrDefault(emptyList()).filterNot { it.id in applied }
    }
}
