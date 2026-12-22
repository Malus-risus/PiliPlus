package com.example.piliplus.feature.tools

import java.io.StringReader
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource

class DlnaClientTest {
    private val service = "urn:schemas-upnp-org:service:AVTransport:1"
    private fun document(xml: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(InputSource(StringReader(xml)))

    @Test fun namespacedDescriptionsUseUrlBaseAndPreserveRootDeviceIdentity() {
        val xml = """<root xmlns="urn:schemas-upnp-org:device-1-0"><URLBase>http://192.168.1.2:1400/base/</URLBase><device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><friendlyName>TV &amp; Room</friendlyName><UDN>uuid:root</UDN>
            <serviceList><service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType><controlURL>/volume</controlURL></service>
            <service><serviceType>$service</serviceType><controlURL>_urn:schemas-upnp-org:service:AVTransport_control</controlURL></service></serviceList>
            <deviceList><device><friendlyName>Embedded</friendlyName><UDN>uuid:embedded</UDN></device></deviceList>
        </device></root>"""
        val device = DlnaClient.parseDescription("http://192.168.1.2:1400/xml/device.xml", xml)!!
        assertEquals("uuid:root", device.id)
        assertEquals("TV & Room", device.name)
        assertEquals("http://192.168.1.2:1400/base/_urn:schemas-upnp-org:service:AVTransport_control", device.controlUrl)
        assertEquals(service, device.serviceType)
    }

    @Test fun descriptionsResolveRelativeAndRootControlsAndIgnoreMissingTransport() {
        fun xml(control: String) = """<root><device><friendlyName>TV</friendlyName><serviceList><service><serviceType>$service</serviceType><controlURL>$control</controlURL></service></serviceList></device></root>"""
        val location = "http://192.168.1.2:1400/xml/device.xml"
        assertEquals("http://192.168.1.2:1400/xml/control", DlnaClient.parseDescription(location, xml("control"))!!.controlUrl)
        assertEquals("http://192.168.1.2:1400/control?a=1&b=2", DlnaClient.parseDescription(location, xml("/control?a=1&amp;b=2"))!!.controlUrl)
        assertNull(DlnaClient.parseDescription(location, "<root><device><friendlyName>TV</friendlyName></device></root>"))
        assertTrue(runCatching { DlnaClient.parseDescription(location, xml("file:///tmp/control")) }.isFailure)
        assertTrue(runCatching { DlnaClient.resolveControlUrl("http://user:pass@192.168.1.2/device.xml", "/control") }.isFailure)
    }

    @Test fun externalEntitiesAndDocTypesAreRejectedBeforeParsing() {
        val xml = """<!DOCTYPE root [<!ENTITY secret SYSTEM "file:///private-data">]><root><device><friendlyName>&secret;</friendlyName></device></root>"""
        assertTrue(runCatching { DlnaClient.parseDescription("http://192.168.1.2/device.xml", xml) }.isFailure)
        assertTrue(runCatching { DlnaClient.xmlLeafValues(xml) }.isFailure)
    }

    @Test fun mediaMetadataAndSoapArgumentsRoundTripEscapedTitlesAndUrls() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse.Builder().body("<s:Envelope xmlns:s='http://schemas.xmlsoap.org/soap/envelope/'><s:Body><u:SetAVTransportURIResponse xmlns:u='$service'/></s:Body></s:Envelope>").build())
            val device = DlnaDevice("id", "TV", server.url("/device.xml").toString(), server.url("/control").toString(), service)
            val url = "https://example.test/video.mp4?a=1&b=2"
            val title = "Title <&> \"quote\" 'apostrophe'"
            val metadata = DlnaClient.mediaMetadata(url, title)
            DlnaClient.soap(device, "SetAVTransportURI", mapOf("CurrentURI" to url, "CurrentURIMetaData" to metadata))
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("POST /control HTTP/1.1", request.requestLine)
            assertEquals("\"$service#SetAVTransportURI\"", request.headers["SOAPAction"])
            assertTrue(request.headers["Content-Type"].orEmpty().startsWith("text/xml"))
            val envelope = document(request.body!!.utf8())
            assertEquals("0", envelope.getElementsByTagName("InstanceID").item(0).textContent)
            assertEquals(url, envelope.getElementsByTagName("CurrentURI").item(0).textContent)
            val media = document(envelope.getElementsByTagName("CurrentURIMetaData").item(0).textContent)
            assertEquals(title, media.getElementsByTagNameNS("*", "title").item(0).textContent)
            assertEquals(url, media.getElementsByTagName("res").item(0).textContent)
        } finally { server.close() }
    }

    @Test fun soapFaultsRemainFailuresEvenOnHttp200AndHttpErrorsCannotPass() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val device = DlnaDevice("id", "TV", server.url("/device.xml").toString(), server.url("/control").toString(), service)
            val fault = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault><detail><UPnPError><errorCode>701</errorCode><errorDescription>Transition &amp; unavailable</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"""
            for (status in listOf(200, 500)) {
                server.enqueue(MockResponse.Builder().code(status).body(fault).build())
                assertEquals("Transition & unavailable", runCatching { DlnaClient.soap(device, "Play", mapOf("Speed" to "1")) }.exceptionOrNull()!!.message)
            }
            server.enqueue(MockResponse.Builder().code(500).body("").build())
            assertTrue(runCatching { DlnaClient.soap(device, "Pause") }.isFailure)
        } finally { server.close() }
    }

    @Test fun positionsPreserveFractionalSecondsAndRejectInvalidOrOverflowingClocks() {
        assertEquals(3_723_250L, DlnaClient.parseTime("01:02:03.250"))
        assertEquals(0L, DlnaClient.parseTime("00:00:00"))
        for (value in listOf(null, "NOT_IMPLEMENTED", "-1:00:00", "00:60:00", "00:00:60", "00:00:NaN", "9223372036854775807:00:00")) {
            assertEquals(value, 0L, DlnaClient.parseTime(value))
        }
        assertEquals("100:00:00", DlnaClient.formatTime(360_000_000))
        assertTrue(runCatching { DlnaClient.formatTime(-1) }.isFailure)
    }
}
