package com.example

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.network.PowerModeCoordinator
import com.example.network.PowerPosture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class Wave3PowerReceiverRobolectricTest {

    @Test
    fun screenBroadcasts_updatePowerModeCoordinatorPostureAndResourcesExist() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PowerModeCoordinator.init(context)
        PowerModeCoordinator.resetForTest(
            screenInteractive = true,
            gatewayRunning = false,
            clientConnected = false,
            activeStreams = 0
        )

        assertEquals("BOOST", context.getString(R.string.power_posture_boost))
        assertEquals("ECO", context.getString(R.string.power_posture_eco))
        assertEquals("DEEP WAIT", context.getString(R.string.power_posture_deep))

        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertFalse(PowerModeCoordinator.state.value.screenInteractive)
        assertEquals(PowerPosture.DEEP_EVENT_WAIT, PowerModeCoordinator.state.value.posture)

        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(PowerModeCoordinator.state.value.screenInteractive)
        assertEquals(PowerPosture.ACTIVE_BOOST, PowerModeCoordinator.state.value.posture)
        assertEquals("screen_on", PowerModeCoordinator.state.value.lastWakeReason)
    }
}
