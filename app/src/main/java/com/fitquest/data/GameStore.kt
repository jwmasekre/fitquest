package com.fitquest.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import com.fitquest.game.GameState
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.ZoneId

private val json = Json {
    ignoreUnknownKeys = true // tolerate fields removed in later versions
    encodeDefaults = true
}

object GameStateSerializer : Serializer<GameState> {
    override val defaultValue: GameState
        get() {
            val zone = ZoneId.systemDefault()
            val startOfToday = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
            return GameState.newGame(System.currentTimeMillis(), startOfToday)
        }

    override suspend fun readFrom(input: InputStream): GameState = try {
        json.decodeFromString(GameState.serializer(), input.readBytes().decodeToString()).also { validate(it) }
    } catch (e: SerializationException) {
        throw CorruptionException("Unreadable save", e)
    } catch (e: IllegalArgumentException) {
        throw CorruptionException("Unreadable save", e)
    }

    /** Pre-release: a save from the old placeholder map (unknown location ids) starts a new game. */
    private fun validate(s: GameState) {
        val ids = listOfNotNull(s.locationId, s.travel?.toId, s.travel?.fromId, s.home?.townId)
        if (ids.any { it !in com.fitquest.game.GameData.locations }) {
            throw CorruptionException("Save uses locations that no longer exist")
        }
    }

    override suspend fun writeTo(t: GameState, output: OutputStream) {
        output.write(json.encodeToString(GameState.serializer(), t).encodeToByteArray())
    }
}

/**
 * Single save file shared by the UI and the background sync worker (same process).
 * Pre-release: an unreadable or old-format save is replaced with a new game.
 */
val Context.gameStore: DataStore<GameState> by dataStore(
    fileName = "save.json",
    serializer = GameStateSerializer,
    corruptionHandler = ReplaceFileCorruptionHandler { GameStateSerializer.defaultValue },
)
