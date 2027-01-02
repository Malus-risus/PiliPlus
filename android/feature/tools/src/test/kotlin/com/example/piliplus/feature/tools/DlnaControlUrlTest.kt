package com.example.piliplus.feature.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class DlnaControlUrlTest {
    @Test fun legacyLeboControlPathRemainsRelative() {
        assertEquals("http://192.168.1.2:1400/xml/_urn:schemas-upnp-org:service:AVTransport_control", DlnaClient.resolveControlUrl("http://192.168.1.2:1400/xml/device.xml", "_urn:schemas-upnp-org:service:AVTransport_control"))
    }
    @Test fun absoluteAndRootControlUrlsRemainIntact() {
        assertEquals("http://192.168.1.2:1400/control", DlnaClient.resolveControlUrl("http://192.168.1.2:1400/device.xml", "/control"))
        assertEquals("http://192.168.1.3/control", DlnaClient.resolveControlUrl("http://192.168.1.2/device.xml", "http://192.168.1.3/control"))
    }
    @Test fun seekUsesUpnpClockFormat() { assertEquals("01:02:03", DlnaClient.formatTime(3_723_000)) }
}
