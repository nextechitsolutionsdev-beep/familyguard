package com.familyguard.child.service

import android.content.Context
import com.familyguard.child.data.Prefs
import com.familyguard.child.policy.AppTotals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Live numbers shown on the child's "My rules today" screen. */
data class LiveStatus(
    val usedSeconds: Map<String, Long> = emptyMap(),
    val bytesToday: Long = 0,
    val updatedAt: Long = 0,
)

object StatusStore {
    private val _state = MutableStateFlow(LiveStatus())
    val state: StateFlow<LiveStatus> = _state

    fun update(@Suppress("UNUSED_PARAMETER") ctx: Context, totals: Map<String, AppTotals>, bytes: Long) {
        _state.value = LiveStatus(totals.mapValues { it.value.foregroundSeconds }, bytes, System.currentTimeMillis())
    }

    fun clear() {
        _state.value = LiveStatus()
    }

    @Suppress("unused")
    fun lastSync(ctx: Context) = Prefs(ctx).lastSyncAt
}
