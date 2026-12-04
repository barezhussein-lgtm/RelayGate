package com.example.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

enum class PowerPosture(val label: String, val badge: String) {
    ACTIVE_BOOST(label = "Active Boost", badge = "Boost"),
    TUNNEL_ECO_IDLE(label = "Eco Standby", badge = "Eco"),
    DEEP_EVENT_WAIT(label = "Event Wait", badge = "Deep")
}

@Immutable
data class PowerPostureState(
    val posture: PowerPosture = PowerPosture.ACTIVE_BOOST,
    val screenInteractive: Boolean = true,
    val gatewayRunning: Boolean = false,
    val clientConnected: Boolean = false,
    val activeStreams: Int = 0,
    val deepWaitEnteredCount: Long = 0L,
    val eventWakeupCount: Long = 0L,
    val lastWakeReason: String = "init"
)

@Immutable
data class DataPlaneEfficiencyState(
    val nioActiveSessions: Int = 0,
    val nioTotalSessions: Long = 0L,
    val directPoolAvailable: Int = 0,
    val directPoolInUse: Int = 0,
    val directPoolHitRatePercent: Int = 0,
    val httpPoolActive: Int = 0,
    val httpPoolHitRatePercent: Int = 0
)

/**
 * Coordinates screen-interactive state and active proxy/tunnel workloads into three clear power
 * postures ([PowerPosture.ACTIVE_BOOST], [PowerPosture.TUNNEL_ECO_IDLE], and
 * [PowerPosture.DEEP_EVENT_WAIT]) with instant OS-event wakeups instead of wasteful background timers.
 */
object PowerModeCoordinator {

    private val initialized = AtomicBoolean(false)
    private val stateLock = Any()

    private val _state = MutableStateFlow(PowerPostureState())
    val state: StateFlow<PowerPostureState> = _state.asStateFlow()

    private val _wakeEvents = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val wakeEvents: SharedFlow<String> = _wakeEvents.asSharedFlow()

    fun computePosture(
        screenInteractive: Boolean,
        gatewayRunning: Boolean,
        clientConnected: Boolean,
        activeStreams: Int
    ): PowerPosture = when {
        screenInteractive -> PowerPosture.ACTIVE_BOOST
        activeStreams > 0 || gatewayRunning || clientConnected -> PowerPosture.TUNNEL_ECO_IDLE
        else -> PowerPosture.DEEP_EVENT_WAIT
    }

    fun init(context: Context) {
        val appContext = context.applicationContext ?: context
        val initialInteractive = runCatching {
            (appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        }.getOrDefault(true)

        if (!initialized.compareAndSet(false, true)) {
            onScreenInteractiveChanged(initialInteractive, reason = "init_sync")
            return
        }

        onScreenInteractiveChanged(initialInteractive, reason = "init")

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON -> onScreenInteractiveChanged(true, reason = "screen_on")
                    Intent.ACTION_USER_PRESENT -> onScreenInteractiveChanged(true, reason = "user_present")
                    Intent.ACTION_SCREEN_OFF -> onScreenInteractiveChanged(false, reason = "screen_off")
                }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(receiver, filter)
            }
        }
    }

    fun onScreenInteractiveChanged(interactive: Boolean, reason: String = if (interactive) "screen_on" else "screen_off") {
        var shouldEmitWake = false
        synchronized(stateLock) {
            val prev = _state.value
            val nextPosture = computePosture(
                screenInteractive = interactive,
                gatewayRunning = prev.gatewayRunning,
                clientConnected = prev.clientConnected,
                activeStreams = prev.activeStreams
            )
            if (prev.screenInteractive == interactive && prev.posture == nextPosture) {
                return
            }
            val enteredDeepWait = prev.posture != PowerPosture.DEEP_EVENT_WAIT &&
                nextPosture == PowerPosture.DEEP_EVENT_WAIT
            val wakingUp = interactive && !prev.screenInteractive
            shouldEmitWake = wakingUp
            _state.value = prev.copy(
                posture = nextPosture,
                screenInteractive = interactive,
                deepWaitEnteredCount = prev.deepWaitEnteredCount + if (enteredDeepWait) 1L else 0L,
                eventWakeupCount = prev.eventWakeupCount + if (wakingUp) 1L else 0L,
                lastWakeReason = if (wakingUp) reason else prev.lastWakeReason
            )
        }
        if (shouldEmitWake) {
            _wakeEvents.tryEmit(reason)
        }
    }

    fun reportWorkload(
        gatewayRunning: Boolean? = null,
        clientConnected: Boolean? = null,
        activeStreams: Int? = null,
        trafficPulse: Boolean = false,
        wakeReason: String? = null
    ) {
        var emitReason: String? = null
        synchronized(stateLock) {
            val prev = _state.value
            val nextGw = gatewayRunning ?: prev.gatewayRunning
            val nextClient = clientConnected ?: prev.clientConnected
            val nextStreams = (activeStreams ?: prev.activeStreams).coerceAtLeast(0)
            val nextPosture = computePosture(
                screenInteractive = prev.screenInteractive,
                gatewayRunning = nextGw,
                clientConnected = nextClient,
                activeStreams = nextStreams
            )
            val leftDeepWait = prev.posture == PowerPosture.DEEP_EVENT_WAIT &&
                nextPosture != PowerPosture.DEEP_EVENT_WAIT
            val enteredDeepWait = prev.posture != PowerPosture.DEEP_EVENT_WAIT &&
                nextPosture == PowerPosture.DEEP_EVENT_WAIT
            val shouldNotify = trafficPulse || leftDeepWait || wakeReason != null
            if (!shouldNotify &&
                prev.gatewayRunning == nextGw &&
                prev.clientConnected == nextClient &&
                prev.activeStreams == nextStreams &&
                prev.posture == nextPosture
            ) {
                return
            }
            val reasonText = wakeReason ?: when {
                trafficPulse -> "traffic_pulse"
                leftDeepWait -> "workload_active"
                else -> prev.lastWakeReason
            }
            if (trafficPulse || leftDeepWait || wakeReason != null) {
                emitReason = reasonText
            }
            _state.value = prev.copy(
                posture = nextPosture,
                gatewayRunning = nextGw,
                clientConnected = nextClient,
                activeStreams = nextStreams,
                deepWaitEnteredCount = prev.deepWaitEnteredCount + if (enteredDeepWait) 1L else 0L,
                eventWakeupCount = prev.eventWakeupCount + if (emitReason != null) 1L else 0L,
                lastWakeReason = if (emitReason != null) reasonText else prev.lastWakeReason
            )
        }
        emitReason?.let { _wakeEvents.tryEmit(it) }
    }

    fun notifyEventWakeup(reason: String) {
        synchronized(stateLock) {
            val prev = _state.value
            _state.value = prev.copy(
                eventWakeupCount = prev.eventWakeupCount + 1L,
                lastWakeReason = reason
            )
        }
        _wakeEvents.tryEmit(reason)
    }

    suspend fun awaitAnyWakeup(): String = wakeEvents.first()

    suspend fun awaitWakeupOrTimeout(timeoutMs: Long): String? {
        if (timeoutMs <= 0L) return null
        return withTimeoutOrNull(timeoutMs) { wakeEvents.first() }
    }

    fun isDeepEventWait(): Boolean = _state.value.posture == PowerPosture.DEEP_EVENT_WAIT

    fun resetForTest(
        screenInteractive: Boolean = true,
        gatewayRunning: Boolean = false,
        clientConnected: Boolean = false,
        activeStreams: Int = 0
    ) {
        synchronized(stateLock) {
            _state.value = PowerPostureState(
                posture = computePosture(screenInteractive, gatewayRunning, clientConnected, activeStreams),
                screenInteractive = screenInteractive,
                gatewayRunning = gatewayRunning,
                clientConnected = clientConnected,
                activeStreams = activeStreams.coerceAtLeast(0)
            )
        }
    }
}
