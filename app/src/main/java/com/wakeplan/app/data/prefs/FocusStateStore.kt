package com.wakeplan.app.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.wakeplan.app.focus.FocusConfig
import com.wakeplan.app.focus.FocusPhase
import com.wakeplan.app.focus.FocusState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant

@Singleton
class FocusStateStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun read(): FocusState? {
        val raw = dataStore.data.first()[KEY_ACTIVE_FOCUS] ?: return null
        return raw.toFocusStateOrNull()
    }

    suspend fun save(state: FocusState) {
        dataStore.edit {
            it[KEY_ACTIVE_FOCUS] = json.encodeToString(StoredFocusState.serializer(), state.toStored())
        }
    }

    suspend fun saveIfUnchanged(expected: FocusState?, updated: FocusState) {
        dataStore.edit { preferences ->
            if (preferences[KEY_ACTIVE_FOCUS].toFocusStateOrNull() == expected) {
                preferences[KEY_ACTIVE_FOCUS] = json.encodeToString(
                    StoredFocusState.serializer(),
                    updated.toStored(),
                )
            }
        }
    }

    suspend fun clearIfMatches(expected: FocusState) {
        dataStore.edit { preferences ->
            if (preferences[KEY_ACTIVE_FOCUS].toFocusStateOrNull() == expected) {
                preferences.remove(KEY_ACTIVE_FOCUS)
            }
        }
    }

    private fun String?.toFocusStateOrNull(): FocusState? {
        val raw = this ?: return null
        return try {
            json.decodeFromString(StoredFocusState.serializer(), raw).toFocusState()
        } catch (_: RuntimeException) {
            null
        }
    }

    companion object {
        private val KEY_ACTIVE_FOCUS = stringPreferencesKey("active_focus_state")
    }
}

@Serializable
private data class StoredFocusState(
    val completionId: String,
    val taskId: String,
    val planId: String,
    val taskTitle: String,
    val phase: FocusPhase,
    val phaseEndsAtMillis: Long,
    val currentRoundStartedAtMillis: Long,
    val completedFocusRounds: Int,
    val running: Boolean,
    val config: FocusConfig,
)

private fun FocusState.toStored() = StoredFocusState(
    completionId = completionId,
    taskId = taskId,
    planId = planId,
    taskTitle = taskTitle,
    phase = phase,
    phaseEndsAtMillis = phaseEndsAt.toEpochMilli(),
    currentRoundStartedAtMillis = currentRoundStartedAt.toEpochMilli(),
    completedFocusRounds = completedFocusRounds,
    running = running,
    config = config,
)

private fun StoredFocusState.toFocusState() = FocusState(
    completionId = completionId,
    taskId = taskId,
    planId = planId,
    taskTitle = taskTitle,
    phase = phase,
    phaseEndsAt = Instant.ofEpochMilli(phaseEndsAtMillis),
    currentRoundStartedAt = Instant.ofEpochMilli(currentRoundStartedAtMillis),
    completedFocusRounds = completedFocusRounds,
    running = running,
    config = config,
)
