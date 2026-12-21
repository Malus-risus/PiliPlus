package com.example.piliplus.feature.tools

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.net.SocketTimeoutException
import kotlin.coroutines.coroutineContext

data class DlnaDevice(val id: String, val name: String, val location: String, val controlUrl: String, val serviceType: String)
data class DlnaPosition(val durationMs: Long, val positionMs: Long)

/** SSDP MediaRenderer discovery and UPnP AVTransport control, without a Flutter engine. */
class DlnaClient(context: Context) {
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    suspend fun discover(searchSeconds: Int = 6): List<DlnaDevice> = withContext(Dispatchers.IO) {
        require(searchSeconds in 1..20)
        val multicastLock = wifi?.createMulticastLock("PiliPlus-DLNA")?.apply { setReferenceCounted(false); acquire() }
        try {
            val locations = linkedSetOf<String>()
            DatagramSocket().use { socket ->
                socket.soTimeout = 350
                val destination = InetAddress.getByName("239.255.255.250")
                listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:service:AVTransport:1").forEach { type ->
                    val message = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $type\r\n\r\n".toByteArray(Charsets.UTF_8)
                    socket.send(DatagramPacket(message, message.size, destination, 1900))
                }
                val deadline = System.nanoTime() + searchSeconds * 1_000_000_000L
                while (System.nanoTime() < deadline && locations.size < 32) {
                    coroutineContext.ensureActive()
                    try {
                        val packet = DatagramPacket(ByteArray(65_507), 65_507)
                        socket.receive(packet)
                        val response = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        response.lineSequence().firstOrNull { it.substringBefore(':').equals("LOCATION", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()?.let { value -> if (runCatching { ToolsHttp.httpUri(value) }.isSuccess) locations += value }
                    } catch (_: SocketTimeoutException) {
                        // Recheck cancellation and the bounded discovery deadline.
                    }
                }
            }
            val devices = mutableListOf<DlnaDevice>()
            for (location in locations) {
                coroutineContext.ensureActive()
                try {
                    val response = ToolsHttp.request(location).requireSuccess()
                    parseDescription(location, response)?.let(devices::add)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    ToolLog.add("DLNA", "设备描述读取失败: ${error.message}")
                }
            }
            devices.distinctBy { it.id }.sortedBy { it.name }
        } finally {
            multicastLock?.takeIf { it.isHeld }?.release()
        }
    }

    suspend fun setMedia(device: DlnaDevice, mediaUrl: String, title: String) {
        ToolsHttp.httpUri(mediaUrl)
        val metadata = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${escape(title)}</dc:title><upnp:class>object.item.videoItem</upnp:class><res protocolInfo=\"http-get:*:video/mp4:*\">${escape(mediaUrl)}</res></item></DIDL-Lite>"
        soap(device, "SetAVTransportURI", mapOf("CurrentURI" to mediaUrl, "CurrentURIMetaData" to metadata))
        ToolLog.add("DLNA", "已设置投屏媒体: ${device.name}")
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

    private suspend fun soap(device: DlnaDevice, action: String, arguments: Map<String, String> = emptyMap()): Map<String, String> {
        require(Regex("^[A-Za-z0-9_:.-]+$").matches(device.serviceType))
        val params = mapOf("InstanceID" to "0") + arguments
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"${escape(device.serviceType)}\">${params.entries.joinToString("") { "<${it.key}>${escape(it.value)}</${it.key}>" }}</u:$action></s:Body></s:Envelope>"
        val response = ToolsHttp.request(device.controlUrl, method = "POST", rawBody = body, contentType = "text/xml; charset=utf-8",
            headers = mapOf("SOAPAction" to "\"${device.serviceType}#$action\""))
        val values = xmlLeafValues(response.body)
        check(response.status in 200..299 && values["errorCode"] == null) { values["errorDescription"] ?: "投屏设备返回 HTTP ${response.status}" }
        return values
    }

    private fun parseDescription(location: String, xml: String): DlnaDevice? {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        var name = "投屏设备"
        var id = location
        var base = location
        var serviceType = ""
        var controlUrl = ""
        var insideService = false
        var transport: Pair<String, String>? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.DOCDECL) error("设备描述包含不支持的文档声明")
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "service" -> { insideService = true; serviceType = ""; controlUrl = "" }
                    "friendlyName" -> name = parser.nextText()
                    "UDN" -> id = parser.nextText()
                    "URLBase" -> base = parser.nextText().ifBlank { location }
                    "serviceType" -> if (insideService) serviceType = parser.nextText()
                    "controlURL" -> if (insideService) controlUrl = parser.nextText()
                }
            } else if (event == XmlPullParser.END_TAG && parser.name == "service") {
                if (serviceType.startsWith("urn:schemas-upnp-org:service:AVTransport:") && controlUrl.isNotBlank()) transport = serviceType to controlUrl
                insideService = false
            }
            event = parser.next()
        }
        val service = transport ?: return null
        val control = resolveControlUrl(base, service.second)
        ToolsHttp.httpUri(control)
        return DlnaDevice(id, name, location, control, service.first)
    }

    private fun xmlLeafValues(xml: String): Map<String, String> {
        if (xml.isBlank()) return emptyMap()
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val result = mutableMapOf<String, String>()
        var tag = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.DOCDECL) error("不支持的文档声明")
            when (event) {
                XmlPullParser.START_TAG -> tag = parser.name
                XmlPullParser.TEXT -> if (tag.isNotEmpty() && parser.text.isNotBlank()) result[tag] = parser.text.trim()
                XmlPullParser.END_TAG -> tag = ""
            }
            event = parser.next()
        }
        return result
    }

    companion object {
        /** Preserve the fork's Lebo fix: _urn: control paths are relative, not schemes. */
        fun resolveControlUrl(base: String, control: String): String = URI(base).resolve(
            if (control.startsWith("_urn:schemas-upnp-org:service:")) "./$control" else control
        ).toString()
        fun formatTime(milliseconds: Long): String {
            val seconds = milliseconds / 1_000
            return "%02d:%02d:%02d".format(java.util.Locale.ROOT, seconds / 3_600, seconds / 60 % 60, seconds % 60)
        }
        private fun parseTime(text: String?): Long = text?.split(':')?.takeIf { it.size == 3 }?.let { parts ->
            val hours = parts[0].toLongOrNull() ?: return@let 0L
            val minutes = parts[1].toLongOrNull() ?: return@let 0L
            val seconds = parts[2].toDoubleOrNull() ?: return@let 0L
            ((hours * 3_600 + minutes * 60) * 1_000 + seconds * 1_000).toLong()
        } ?: 0L
        private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    }
}
