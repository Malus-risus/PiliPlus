package com.example.piliplus.feature.tools

import android.content.Context
import android.net.wifi.WifiManager
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.net.SocketTimeoutException
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

data class DlnaDevice(val id: String, val name: String, val location: String, val controlUrl: String, val serviceType: String)
data class DlnaPosition(val durationMs: Long, val positionMs: Long)

/** SSDP MediaRenderer discovery and UPnP AVTransport control, without a Flutter engine. */
class DlnaClient(context: Context?) {
    private val wifi = context?.applicationContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    suspend fun discover(searchSeconds: Int = 20, onDevices: (List<DlnaDevice>) -> Unit = {}): List<DlnaDevice> = withContext(Dispatchers.IO) {
        require(searchSeconds in 1..20)
        val multicastLock = wifi?.createMulticastLock("PiliPlus-DLNA")?.apply { setReferenceCounted(false); acquire() }
        val devices = linkedMapOf<String, DlnaDevice>()
        try {
            withTimeoutOrNull(searchSeconds * 1_000L) {
                coroutineScope {
                    val locations = linkedSetOf<String>()
                    DatagramSocket().use { socket ->
                        socket.soTimeout = 350
                        val destination = InetAddress.getByName("239.255.255.250")
                        listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:service:AVTransport:1").forEach { type ->
                            val message = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $type\r\n\r\n".toByteArray(Charsets.UTF_8)
                            socket.send(DatagramPacket(message, message.size, destination, 1900))
                        }
                        while (true) {
                            coroutineContext.ensureActive()
                            try {
                                val packet = DatagramPacket(ByteArray(65_507), 65_507)
                                socket.receive(packet)
                                val response = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                                val location = response.lineSequence()
                                    .firstOrNull { it.substringBefore(':').trim().equals("LOCATION", ignoreCase = true) }
                                    ?.substringAfter(':')?.trim() ?: continue
                                // shortcut: inspect at most 32 descriptions per search, raise this for larger LANs.
                                if (locations.size >= 32 || runCatching { ToolsHttp.httpUri(location) }.isFailure || !locations.add(location)) continue
                                launch {
                                    try {
                                        val xml = ToolsHttp.request(location).requireSuccess()
                                        parseDescription(location, xml)?.let { device ->
                                            synchronized(devices) {
                                                devices[device.id] = device
                                                onDevices(devices.values.toList())
                                            }
                                        }
                                    } catch (cancelled: CancellationException) { throw cancelled }
                                    catch (error: Exception) { ToolLog.report("DLNA", "设备描述读取失败", error) }
                                }
                            } catch (_: SocketTimeoutException) {
                                // Recheck cancellation and the Flutter baseline's 20-second deadline.
                            }
                        }
                    }
                }
            }
            synchronized(devices) { devices.values.toList() }
        } finally {
            multicastLock?.takeIf { it.isHeld }?.release()
        }
    }

    internal suspend fun transfer(previous: DlnaDevice?, device: DlnaDevice, mediaUrl: String, title: String) {
        if (previous?.id == device.id) return
        ToolsHttp.httpUri(mediaUrl)
        if (previous != null) {
            try { pause(previous) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { ToolLog.report("DLNA", "暂停投屏失败", error) }
        }
        setMedia(device, mediaUrl, title)
        play(device)
    }

    suspend fun setMedia(device: DlnaDevice, mediaUrl: String, title: String) {
        ToolsHttp.httpUri(mediaUrl)
        soap(device, "SetAVTransportURI", mapOf("CurrentURI" to mediaUrl, "CurrentURIMetaData" to mediaMetadata(mediaUrl, title)))
    }
    suspend fun play(device: DlnaDevice) { soap(device, "Play", mapOf("Speed" to "1")) }
    suspend fun pause(device: DlnaDevice) { soap(device, "Pause") }
    suspend fun stop(device: DlnaDevice) { soap(device, "Stop") }
    suspend fun seek(device: DlnaDevice, positionMs: Long) {
        require(positionMs >= 0)
        soap(device, "Seek", mapOf("Unit" to "REL_TIME", "Target" to formatTime(positionMs)))
    }
    suspend fun position(device: DlnaDevice): DlnaPosition {
        val result = soap(device, "GetPositionInfo")
        return DlnaPosition(parseTime(result["TrackDuration"]), parseTime(result["RelTime"]))
    }

    companion object {
        internal suspend fun soap(device: DlnaDevice, action: String, arguments: Map<String, String> = emptyMap()): Map<String, String> {
            require(Regex("^[A-Za-z0-9_:.-]+$").matches(device.serviceType))
            val params = mapOf("InstanceID" to "0") + arguments
            val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"${escape(device.serviceType)}\">${params.entries.joinToString("") { "<${it.key}>${escape(it.value)}</${it.key}>" }}</u:$action></s:Body></s:Envelope>"
            val response = ToolsHttp.request(device.controlUrl, method = "POST", rawBody = body, contentType = "text/xml; charset=utf-8",
                headers = mapOf("SOAPAction" to "\"${device.serviceType}#$action\""))
            val values = xmlLeafValues(response.body)
            check(response.status in 200..299 && values["errorCode"] == null && "faultcode" !in values && "faultstring" !in values && "Fault" !in values) { values["errorDescription"] ?: "投屏设备返回 HTTP ${response.status}" }
            return values
        }

        internal fun parseDescription(location: String, xml: String): DlnaDevice? {
            ToolsHttp.httpUri(location)
            val document = parseXml(xml)
            val nodes = document.getElementsByTagNameNS("*", "device")
            val candidates = (0 until nodes.length).map { nodes.item(it) as Element }
            val device = candidates.firstOrNull { it.childText("deviceType")?.startsWith("urn:schemas-upnp-org:device:MediaRenderer:") == true }
                ?: candidates.firstOrNull() ?: return null
            val services = device.getElementsByTagNameNS("*", "service")
            val transport = (0 until services.length).map { services.item(it) as Element }.firstOrNull {
                it.childText("serviceType")?.startsWith("urn:schemas-upnp-org:service:AVTransport:") == true && !it.childText("controlURL").isNullOrBlank()
            } ?: return null
            val base = document.documentElement.childText("URLBase")?.takeIf(String::isNotBlank)
                ?.let { URI(location).resolve(it).toString() } ?: location
            return DlnaDevice(
                device.childText("UDN")?.takeIf(String::isNotBlank) ?: location,
                device.childText("friendlyName")?.takeIf(String::isNotBlank) ?: "投屏设备",
                location, resolveControlUrl(base, checkNotNull(transport.childText("controlURL"))),
                checkNotNull(transport.childText("serviceType")),
            )
        }

        internal fun xmlLeafValues(xml: String): Map<String, String> {
            if (xml.isBlank()) return emptyMap()
            val nodes = parseXml(xml).getElementsByTagName("*")
            return buildMap {
                for (index in 0 until nodes.length) {
                    val element = nodes.item(index) as Element
                    if ((0 until element.childNodes.length).none { element.childNodes.item(it) is Element }) {
                        put(element.localName ?: element.tagName, element.textContent.trim())
                    }
                }
            }
        }

        private fun parseXml(xml: String): Document {
            require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true)) { "不支持的文档声明" }
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false }
            return factory.newDocumentBuilder().apply {
                setEntityResolver { _, _ -> throw SAXException("不支持的外部实体") }
            }.parse(InputSource(StringReader(xml)))
        }

        private fun Element.childText(name: String): String? {
            for (index in 0 until childNodes.length) {
                val child = childNodes.item(index) as? Element ?: continue
                if ((child.localName ?: child.tagName) == name) return child.textContent.trim()
            }
            return null
        }

        internal fun mediaMetadata(mediaUrl: String, title: String): String =
            "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${escape(title)}</dc:title><upnp:class>object.item.videoItem</upnp:class><res protocolInfo=\"http-get:*:video/mp4:*\">${escape(mediaUrl)}</res></item></DIDL-Lite>"

        /** Preserve the fork's Lebo fix: _urn: control paths are relative, not schemes. */
        fun resolveControlUrl(base: String, control: String): String {
            ToolsHttp.httpUri(base)
            return URI(base).resolve(if (control.startsWith("_urn:schemas-upnp-org:service:")) "./$control" else control)
                .toString().also { ToolsHttp.httpUri(it) }
        }

        fun formatTime(milliseconds: Long): String {
            require(milliseconds >= 0)
            val seconds = milliseconds / 1_000
            return "%02d:%02d:%02d".format(Locale.ROOT, seconds / 3_600, seconds / 60 % 60, seconds % 60)
        }

        internal fun parseTime(text: String?): Long {
            val parts = text?.trim()?.split(':')?.takeIf { it.size == 3 } ?: return 0
            val hours = parts[0].toLongOrNull()?.takeIf { it >= 0 } ?: return 0
            val minutes = parts[1].toLongOrNull()?.takeIf { it in 0..59 } ?: return 0
            val seconds = parts[2].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it < 60 } ?: return 0
            return runCatching {
                Math.addExact(Math.addExact(Math.multiplyExact(hours, 3_600_000L), minutes * 60_000), (seconds * 1_000).toLong())
            }.getOrDefault(0)
        }

        private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    }
}
