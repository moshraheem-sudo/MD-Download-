package com.example.engine.torrent

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class TorrentFileEntry(
    val path: String,
    val lengthBytes: Long
)

data class TorrentMetadata(
    val sourceUri: String,
    val infoHashHex: String,
    val name: String,
    val totalBytes: Long,
    val trackers: List<String>,
    val webSeeds: List<String>,
    val files: List<TorrentFileEntry>,
    val isMagnet: Boolean
)

/**
 * Pure-Kotlin Magnet URI & BitTorrent Bencode (.torrent) parser.
 */
object TorrentParser {

    fun isTorrentOrMagnet(rawInput: String): Boolean {
        val trimmed = rawInput.trim().lowercase()
        return trimmed.startsWith("magnet:?") ||
            trimmed.substringBefore("?").endsWith(".torrent")
    }

    fun parseMagnetUri(magnetUri: String): TorrentMetadata? {
        if (!magnetUri.trim().startsWith("magnet:?", ignoreCase = true)) return null
        val query = magnetUri.trim().substringAfter("?")
        val params = query.split("&")

        var infoHash = ""
        var displayName = ""
        var exactLength = 0L
        val trackers = LinkedHashSet<String>()
        val webSeeds = LinkedHashSet<String>()

        for (param in params) {
            val eqIdx = param.indexOf('=')
            if (eqIdx <= 0) continue
            val key = param.substring(0, eqIdx).lowercase()
            val value = runCatching {
                URLDecoder.decode(param.substring(eqIdx + 1), StandardCharsets.UTF_8.name())
            }.getOrDefault(param.substring(eqIdx + 1))

            when (key) {
                "xt" -> {
                    if (value.startsWith("urn:btih:", ignoreCase = true)) {
                        val rawHash = value.substringAfter("urn:btih:", "")
                        infoHash = if (rawHash.length == 32) base32ToHex(rawHash) else rawHash.lowercase()
                    }
                }
                "dn" -> if (displayName.isBlank()) displayName = value
                "xl" -> exactLength = value.toLongOrNull() ?: exactLength
                "tr" -> if (value.startsWith("http", true) || value.startsWith("udp://", true)) trackers.add(value)
                "ws", "as" -> if (value.startsWith("http", true)) webSeeds.add(value)
            }
        }

        if (infoHash.isBlank()) return null
        val finalName = displayName.ifBlank { "Torrent_${infoHash.take(8)}" }

        return TorrentMetadata(
            sourceUri = magnetUri,
            infoHashHex = infoHash,
            name = finalName,
            totalBytes = exactLength,
            trackers = trackers.toList(),
            webSeeds = webSeeds.toList(),
            files = listOf(TorrentFileEntry(finalName, exactLength)),
            isMagnet = true
        )
    }

    /**
     * Parses a raw `.torrent` Bencode byte array, extracting SHA-1 infoHash, files, trackers, and webSeeds.
     */
    fun parseTorrentBytes(sourceUri: String, data: ByteArray): TorrentMetadata? {
        if (data.isEmpty() || data[0] != 'd'.code.toByte()) return null
        return runCatching {
            val decoder = BencodeDecoder(data)
            val root = decoder.readValue() as? Map<*, *> ?: return null

            val announce = (root["announce"] as? ByteArray)?.toString(StandardCharsets.UTF_8)
            val trackers = LinkedHashSet<String>()
            if (!announce.isNullOrBlank()) trackers.add(announce)

            val announceList = root["announce-list"] as? List<*>
            announceList?.forEach { tier ->
                (tier as? List<*>)?.forEach { tr ->
                    val u = (tr as? ByteArray)?.toString(StandardCharsets.UTF_8)
                    if (!u.isNullOrBlank()) trackers.add(u)
                }
            }

            val webSeeds = LinkedHashSet<String>()
            when (val urlList = root["url-list"]) {
                is ByteArray -> {
                    val u = urlList.toString(StandardCharsets.UTF_8)
                    if (u.startsWith("http", true)) webSeeds.add(u)
                }
                is List<*> -> {
                    urlList.forEach { item ->
                        val u = (item as? ByteArray)?.toString(StandardCharsets.UTF_8)
                        if (!u.isNullOrBlank() && u.startsWith("http", true)) webSeeds.add(u)
                    }
                }
            }

            val info = root["info"] as? Map<*, *> ?: return null
            val infoHashHex = decoder.lastInfoRange?.let { (start, end) ->
                val slice = data.copyOfRange(start, end)
                MessageDigest.getInstance("SHA-1").digest(slice).joinToString("") { "%02x".format(it) }
            }.orEmpty()

            val name = (info["name"] as? ByteArray)?.toString(StandardCharsets.UTF_8)
                ?: "Torrent_${infoHashHex.take(8)}"

            val filesList = mutableListOf<TorrentFileEntry>()
            val multiFiles = info["files"] as? List<*>
            var totalBytes = 0L
            if (multiFiles != null) {
                for (f in multiFiles) {
                    val fMap = f as? Map<*, *> ?: continue
                    val len = (fMap["length"] as? Long) ?: 0L
                    val pathParts = (fMap["path"] as? List<*>)?.mapNotNull {
                        (it as? ByteArray)?.toString(StandardCharsets.UTF_8)
                    } ?: emptyList()
                    totalBytes += len
                    filesList.add(TorrentFileEntry(pathParts.joinToString("/"), len))
                }
            } else {
                totalBytes = (info["length"] as? Long) ?: 0L
                filesList.add(TorrentFileEntry(name, totalBytes))
            }

            TorrentMetadata(
                sourceUri = sourceUri,
                infoHashHex = infoHashHex,
                name = name,
                totalBytes = totalBytes,
                trackers = trackers.toList(),
                webSeeds = webSeeds.toList(),
                files = filesList,
                isMagnet = false
            )
        }.getOrNull()
    }

    private fun base32ToHex(base32: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val clean = base32.uppercase().trimEnd('=')
        var bits = 0
        var value = 0
        val out = StringBuilder()
        for (c in clean) {
            val idx = alphabet.indexOf(c)
            if (idx < 0) continue
            value = (value shl 5) or idx
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.append("%02x".format((value shr bits) and 0xFF))
            }
        }
        return out.toString()
    }

    private class BencodeDecoder(private val data: ByteArray) {
        private var pos = 0
        var lastInfoRange: Pair<Int, Int>? = null

        fun readValue(): Any? {
            if (pos >= data.size) return null
            return when (val b = data[pos].toInt().toChar()) {
                'i' -> readInt()
                'l' -> readList()
                'd' -> readDict()
                in '0'..'9' -> readBytes()
                else -> null
            }
        }

        private fun readInt(): Long {
            pos++ // skip 'i'
            val end = data.indexOf('e'.code.toByte(), pos)
            val str = String(data, pos, end - pos, StandardCharsets.US_ASCII)
            pos = end + 1
            return str.toLongOrNull() ?: 0L
        }

        private fun readBytes(): ByteArray {
            val colon = data.indexOf(':'.code.toByte(), pos)
            val len = String(data, pos, colon - pos, StandardCharsets.US_ASCII).toInt()
            pos = colon + 1
            val slice = data.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }

        private fun readList(): List<Any?> {
            pos++ // skip 'l'
            val list = mutableListOf<Any?>()
            while (pos < data.size && data[pos] != 'e'.code.toByte()) {
                list.add(readValue())
            }
            pos++ // skip 'e'
            return list
        }

        private fun readDict(): Map<String, Any?> {
            pos++ // skip 'd'
            val map = LinkedHashMap<String, Any?>()
            while (pos < data.size && data[pos] != 'e'.code.toByte()) {
                val keyBytes = readBytes()
                val key = keyBytes.toString(StandardCharsets.UTF_8)
                val valStart = pos
                val value = readValue()
                if (key == "info") {
                    lastInfoRange = valStart to pos
                }
                map[key] = value
            }
            pos++ // skip 'e'
            return map
        }

        private fun ByteArray.indexOf(target: Byte, fromIndex: Int): Int {
            for (i in fromIndex until size) {
                if (this[i] == target) return i
            }
            return size
        }
    }
}
