package com.irq.torrent.core.tracker

/**
 * Masks sensitive tracker credentials (passkeys, auth tokens, secret keys, embedded URL userinfo)
 * before emitting logs, UI labels, or diagnostic reports, while keeping the original URLs
 * untouched inside the underlying BitTorrent engine.
 */
object TrackerPrivacySanitizer {

  private const val REDACTED = "***REDACTED***"

  private val SENSITIVE_QUERY_PARAM_REGEX =
      Regex(
          """(?i)([?&](?:passkey|auth|authkey|token|access_token|key|secret|pwd|password|sig|signature|pid|uid|rsskey|torrent_pass)=)([^&#\s]+)"""
      )

  private val USERINFO_REGEX = Regex("""(?i)(https?://|udp://|wss?://)([^/@\s]+@)""")

  private val PATH_PASSKEY_PREFIX_REGEX =
      Regex("""(?i)(/(?:announce|scrape)/)([a-z0-9_-]{16,64})(/|$|\?)""")

  private val PATH_TOKEN_BEFORE_ANNOUNCE_REGEX =
      Regex("""(?i)(/)([a-f0-9]{24,64}|[a-z0-9]{24,64})(/announce(?:/|$|\?))""")

  private val URL_IN_TEXT_REGEX = Regex("""(?i)\b(?:https?|udp|wss?)://[^\s"'<>]+""")

  private val MAGNET_TRACKER_PARAM_REGEX =
      Regex("""(?i)([?&]tr=)([^&\s]+)""")

  fun sanitizeUrl(rawUrl: String): String {
    if (rawUrl.isBlank()) return rawUrl
    var result = rawUrl.trim()
    result = USERINFO_REGEX.replace(result) { mr -> "${mr.groupValues[1]}$REDACTED@" }
    result =
        SENSITIVE_QUERY_PARAM_REGEX.replace(result) { mr -> "${mr.groupValues[1]}$REDACTED" }
    result =
        PATH_PASSKEY_PREFIX_REGEX.replace(result) { mr ->
          "${mr.groupValues[1]}$REDACTED${mr.groupValues[3]}"
        }
    result =
        PATH_TOKEN_BEFORE_ANNOUNCE_REGEX.replace(result) { mr ->
          "${mr.groupValues[1]}$REDACTED${mr.groupValues[3]}"
        }
    return result
  }

  fun sanitizeText(rawText: String): String {
    if (rawText.isBlank()) return rawText
    var result =
        URL_IN_TEXT_REGEX.replace(rawText) { match ->
          sanitizeUrl(match.value)
        }
    result =
        SENSITIVE_QUERY_PARAM_REGEX.replace(result) { mr -> "${mr.groupValues[1]}$REDACTED" }
    result =
        MAGNET_TRACKER_PARAM_REGEX.replace(result) { mr ->
          val encoded = mr.groupValues[2]
          val decoded =
              runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)
          val sanitized = sanitizeUrl(decoded)
          if (sanitized == decoded) {
            mr.value
          } else {
            val reEncoded =
                runCatching { java.net.URLEncoder.encode(sanitized, "UTF-8") }.getOrDefault(sanitized)
            "${mr.groupValues[1]}$reEncoded"
          }
        }
    return result
  }
}
