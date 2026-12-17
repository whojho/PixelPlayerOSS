package io.github.whojho.larpplayer.data.video

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.whojho.larpplayer.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

data class ClipPowerState(
    val isPowerSaveMode: Boolean = false,
    /** 0..100, or -1 when unknown. */
    val batteryPercent: Int = -1,
    val isCharging: Boolean = false,
    val isScreenInteractive: Boolean = true
)

const val CLIP_LOW_BATTERY_PERCENT = 15

/** Battery saver, or under 15% and not charging. Unknown battery level never constrains. */
fun isPowerConstrained(state: ClipPowerState, pauseOnPowerSave: Boolean): Boolean {
    if (!pauseOnPowerSave) return false
    val low = state.batteryPercent in 0 until CLIP_LOW_BATTERY_PERCENT && !state.isCharging
    return state.isPowerSaveMode || low
}

/** Live [ClipPowerState] from PowerManager and the sticky battery broadcast. */
@Singleton
class ClipPowerMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope scope: CoroutineScope
) {
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    val state: StateFlow<ClipPowerState> = callbackFlow {
        var battery: Intent? = null
        fun snapshot(): ClipPowerState {
            val i = battery
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            return ClipPowerState(
                isPowerSaveMode = powerManager.isPowerSaveMode,
                batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else -1,
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL,
                isScreenInteractive = powerManager.isInteractive
            )
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_BATTERY_CHANGED) battery = intent
                trySend(snapshot())
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        battery = context.registerReceiver(receiver, filter)
        trySend(snapshot())
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), ClipPowerState())
}
