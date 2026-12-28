package com.v2ray.ang.ui.main

import androidx.compose.ui.graphics.Color
import com.v2ray.ang.ui.mobile.compose.SaeidPGConnectAmber
import com.v2ray.ang.ui.mobile.compose.SaeidPGConnectAmberText
import com.v2ray.ang.ui.mobile.compose.SaeidPGEmerald
import com.v2ray.ang.ui.mobile.main.MainStatus
import com.v2ray.ang.ui.mobile.main.component.ConnectionBarState
import com.v2ray.ang.ui.mobile.main.component.connectionBarState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/** SaeidPG 2.4.9-Spg4: the bottom connection bar is neutral when stopped, amber while connecting, green once connected. */
class ConnectionBarStateTest {

    @Test
    fun aStoppedServiceIsAlwaysNeutral() {
        assertEquals(ConnectionBarState.Disconnected, connectionBarState(false, MainStatus.Disconnected))
        // A stale connecting status while the service is not running must not paint the bar amber.
        assertEquals(ConnectionBarState.Disconnected, connectionBarState(false, MainStatus.Connecting("connecting…")))
        assertEquals(ConnectionBarState.Disconnected, connectionBarState(false, MainStatus.Connected))
    }

    @Test
    fun aRunningTunnelStillConnectingIsAmberAndNotYetGreen() {
        assertEquals(
            ConnectionBarState.Connecting,
            connectionBarState(true, MainStatus.Connecting("The Aether core is still connecting")),
        )
        assertNotEquals(
            ConnectionBarState.Connected,
            connectionBarState(true, MainStatus.Connecting("connecting…")),
        )
    }

    @Test
    fun aConnectedTunnelIsGreenIncludingWhileTestingOverIt() {
        assertEquals(ConnectionBarState.Connected, connectionBarState(true, MainStatus.Connected))
        assertEquals(ConnectionBarState.Connected, connectionBarState(true, MainStatus.Testing))
        assertEquals(ConnectionBarState.Connected, connectionBarState(true, MainStatus.TestProgress("2/5")))
        assertEquals(
            ConnectionBarState.Connected,
            connectionBarState(true, MainStatus.ConnectionTest(com.v2ray.ang.dto.ConnectionTestResult(-1L))),
        )
    }

    @Test
    fun connectingAndConnectedUseDistinctAmoledFriendlyColors() {
        // Connecting: warm amber accent with gold text; connected: AMOLED Emerald.
        assertEquals(Color(0xFFF59E0B), SaeidPGConnectAmber)
        assertEquals(Color(0xFFFBBF24), SaeidPGConnectAmberText)
        assertEquals(Color(0xFF2DD4A0), SaeidPGEmerald)
        assertNotEquals(SaeidPGConnectAmber, SaeidPGEmerald)
        assertNotEquals(SaeidPGConnectAmberText, SaeidPGEmerald)
    }
}
