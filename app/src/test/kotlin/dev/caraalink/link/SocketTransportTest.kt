package dev.caraalink.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocketTransportTest {
    @Test
    fun acceptsOnlyTheWifiDirectInterface() {
        assertTrue(SocketTransport.acceptsInterface("p2p-wlan0-0"))
        assertFalse(SocketTransport.acceptsInterface("wlan0"))
        assertFalse(SocketTransport.acceptsInterface("lo"))
        assertFalse(SocketTransport.acceptsInterface(null))
    }

    @Test
    fun hotspotModeNeverAcceptsMobileData() {
        assertTrue(SocketTransport.acceptsLanInterface("wlan0"))
        assertTrue(SocketTransport.acceptsLanInterface("ap0"))
        assertTrue(SocketTransport.acceptsLanInterface("swlan0"))
        assertFalse(SocketTransport.acceptsLanInterface("rmnet_data0"))
        assertFalse(SocketTransport.acceptsLanInterface(null))
    }
}
