package com.irq.torrent.core.util

import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Locale

data class ParsedMagnetUri(
    val rawUri: String,
    val infoHash: String,
    val infoHashV2: String? = null,
    val displayName: String?,
    val trackers: List<String>,
    val invalidTrackers: List<String> = emptyList(),
    val exactLength: Long?,
)

object MagnetUriParser {

  private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
  private val ALLOWED_TRACKER_SCHEMES = setOf("http", "https", "udp", "ws", "wss")
  private val ZERO_WIDTH_REGEX = Regex("[\\u200B-\\u200F\\uFEFF]")

  fun sanitizeInput(input: String): String {
    val noZeroWidth = input.replace(ZERO_WIDTH_REGEX, "")
    val noLineBreaks = noZeroWidth.replace("\r", "").replace("\n", "").replace("\t", "").trim()
    if (!noLineBreaks.startsWith("magnet:?", ignoreCase = true)) {
      return noLineBreaks
    }
    val prefixIdx = noLineBreaks.indexOf('?')
    val query = noLineBreaks.substring(prefixIdx + 1)
    // Remove accidental spaces pasted around separators or inside URL/hash tokens while preserving spaces inside dn=
    val cleanedParts =
        query.split("&").mapNotNull { part ->
          val trimmedPart = part.trim()
          if (trimmedPart.isEmpty()) return@mapNotNull null
          val eqIdx = trimmedPart.indexOf('=')
          if (eqIdx <= 0) return@mapNotNull trimmedPart.replace(" ", "")
          val key = trimmedPart.substring(0, eqIdx).trim().lowercase(Locale.ROOT)
          val rawVal = trimmedPart.substring(eqIdx + 1).trim()
          val cleanVal =
              if (key == "dn") {
                rawVal
              } else {
                rawVal.replace(" ", "")
              }
          "$key=$cleanVal"
        }
    return "magnet:?${cleanedParts.joinToString("&")}"
  }

  fun isMagnetUri(input: String): Boolean =
      sanitizeInput(input).startsWith("magnet:?", ignoreCase = true)

  fun isDirectTorrentUrl(input: String): Boolean {
    val trimmed = sanitizeInput(input).lowercase(Locale.ROOT)
    return trimmed.startsWith("http://") || trimmed.startsWith("https://")
  }

  fun isValidTrackerUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isBlank()) return false
    return runCatching {
          val uri = URI(trimmed)
          val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return@runCatching false
          if (scheme !in ALLOWED_TRACKER_SCHEMES) return@runCatching false
          val host = uri.host
          !host.isNullOrBlank()
        }
        .getOrDefault(false)
  }

  fun parse(uri: String): Result<ParsedMagnetUri> = runCatching {
    val sanitized = sanitizeInput(uri)
    require(sanitized.startsWith("magnet:?", ignoreCase = true)) {
      "URI does not start with magnet:?"
    }

    val query = sanitized.substringAfter("?", "")
    require(query.isNotBlank()) { "Magnet URI query is empty" }

    var v1Hash: String? = null
    var v2Hash: String? = null
    var displayName: String? = null
    var exactLength: Long? = null
    val validTrackers = mutableListOf<String>()
    val invalidTrackers = mutableListOf<String>()

    query.split("&").forEach { part ->
      if (part.isBlank()) return@forEach
      val idx = part.indexOf('=')
      if (idx <= 0) return@forEach
      val key = part.substring(0, idx).lowercase(Locale.ROOT)
      val rawValue = part.substring(idx + 1)

      when (key) {
        "xt" -> {
          val decoded = decodePercentOnce(rawValue, plusAsSpace = false).trim()
          if (decoded.startsWith("urn:btih:", ignoreCase = true)) {
            val hashPart = decoded.substringAfter("urn:btih:", "").trim()
            v1Hash = normalizeInfoHash(hashPart)
          } else if (decoded.startsWith("urn:btmh:1220", ignoreCase = true)) {
            val hashPart = decoded.substringAfter("urn:btmh:1220", "").trim()
            if (hashPart.length == 64 && hashPart.all { it.isHexDigit() }) {
              v2Hash = hashPart.lowercase(Locale.ROOT)
            }
          }
        }
        "dn" -> {
          val decoded = decodePercentOnce(rawValue, plusAsSpace = true).trim()
          if (decoded.isNotBlank()) displayName = decoded
        }
        "tr" -> {
          // Single-pass percent decoding; preserve '+' literally inside tracker query strings
          val decoded = decodePercentOnce(rawValue, plusAsSpace = false).trim()
          if (decoded.isNotBlank()) {
            if (isValidTrackerUrl(decoded)) {
              validTrackers.add(decoded)
            } else {
              invalidTrackers.add(decoded)
            }
          }
        }
        "xl" -> {
          exactLength = decodePercentOnce(rawValue, plusAsSpace = false).trim().toLongOrNull()
        }
      }
    }

    val resolvedHash =
        v1Hash ?: v2Hash ?: throw IllegalArgumentException("Missing or invalid urn:btih infoHash in magnet URI")
    ParsedMagnetUri(
        rawUri = sanitized,
        infoHash = resolvedHash,
        infoHashV2 = v2Hash,
        displayName = displayName,
        trackers = validTrackers.distinct(),
        invalidTrackers = invalidTrackers.distinct(),
        exactLength = exactLength,
    )
  }

  /**
   * Decodes `%XX` UTF-8 sequences in a single pass so pre-encoded values are never double-decoded
   * and literal `%` or `+` characters inside tracker URLs are preserved safely.
   */
  fun decodePercentOnce(raw: String, plusAsSpace: Boolean): String {
    if (!raw.contains('%') && (!plusAsSpace || !raw.contains('+'))) {
      return raw
    }
    val out = ByteArrayOutputStream(raw.length)
    var i = 0
    while (i < raw.length) {
      val ch = raw[i]
      if (ch == '%' && i + 2 < raw.length) {
        val hi = raw[i + 1].hexDigitValueOrNull()
        val lo = raw[i + 2].hexDigitValueOrNull()
        if (hi != null && lo != null) {
          out.write((hi shl 4) or lo)
          i += 3
          continue
        }
      }
      if (plusAsSpace && ch == '+') {
        out.write(' '.code)
        i++
      } else if (ch.code < 0x80) {
        out.write(ch.code)
        i++
      } else {
        val bytes = raw.substring(i, i + 1).toByteArray(Charsets.UTF_8)
        out.write(bytes)
        i++
      }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
  }

  fun normalizeInfoHash(rawHash: String): String {
    val clean = rawHash.trim()
    return when (clean.length) {
      40 -> {
        require(clean.all { it.isHexDigit() }) { "Invalid hex infoHash: $clean" }
        clean.lowercase(Locale.ROOT)
      }
      32 -> decodeBase32ToHex(clean.uppercase(Locale.ROOT))
      else -> throw IllegalArgumentException("Unsupported infoHash length (${clean.length}): $clean")
    }
  }

  private fun decodeBase32ToHex(base32: String): String {
    var buffer = 0
    var bitsLeft = 0
    val out = ByteArray(20)
    var outIndex = 0

    for (ch in base32) {
      val valIdx = BASE32_ALPHABET.indexOf(ch)
      require(valIdx >= 0) { "Invalid Base32 character '$ch' in infoHash" }
      buffer = (buffer shl 5) or valIdx
      bitsLeft += 5
      if (bitsLeft >= 8) {
        if (outIndex < out.size) {
          out[outIndex++] = ((buffer shr (bitsLeft - 8)) and 0xFF).toByte()
        }
        bitsLeft -= 8
      }
    }
    require(outIndex == 20) { "Decoded Base32 infoHash must be 20 bytes" }
    return out.joinToString("") { "%02x".format(it) }
  }

  private fun Char.isHexDigit(): Boolean =
      this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

  private fun Char.hexDigitValueOrNull(): Int? =
      when (this) {
        in '0'..'9' -> this - '0'
        in 'a'..'f' -> 10 + (this - 'a')
        in 'A'..'F' -> 10 + (this - 'A')
        else -> null
      }
}
