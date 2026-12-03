package com.irq.torrent.core.tracker

import com.irq.torrent.core.model.TrackerErrorClassification
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.TrackerStatus
import java.util.Locale

/**
 * Centralized Tracker Intelligence Engine:
 * - Classifies HTTP, DNS, timeout, network, and authentication errors accurately.
 * - Distinguishes permanent/auth rejections from transient errors so the engine never
 *   spams futile requests or destroys healthy TorrentHandles.
 */
object TrackerIntelligenceEngine {

  private val AUTH_REQUIRED_KEYWORDS =
      listOf(
          "authentication required",
          "auth required",
          "invalid passkey",
          "bad passkey",
          "passkey",
          "not authorized",
          "not authorised",
          "access denied",
          "login required",
          "private torrent",
          "account disabled",
          "banned client",
      )

  private val HTTP_401_403_REGEX = Regex("""\b(401|403)\b""")
  private val HTTP_404_REGEX = Regex("""\b404\b""")
  private val HTTP_429_REGEX = Regex("""\b429\b""")
  private val HTTP_5XX_REGEX = Regex("""\b5\d{2}\b""")

  fun classifyTrackerError(
      message: String,
      errorCode: Int? = null,
      isPrivateTorrent: Boolean? = null,
  ): TrackerErrorClassification {
    val msg = message.trim().lowercase(Locale.ROOT)
    if (msg.isBlank() && (errorCode == null || errorCode == 0)) {
      return TrackerErrorClassification.NONE
    }

    // 1. Explicit authentication / passkey requirement
    if (AUTH_REQUIRED_KEYWORDS.any { msg.contains(it) }) {
      return TrackerErrorClassification.TRACKER_AUTHENTICATION_REQUIRED
    }

    // 2. HTTP 401 / 403
    if (errorCode == 401 ||
        errorCode == 403 ||
        HTTP_401_403_REGEX.containsMatchIn(msg) ||
        msg.contains("unauthorized") ||
        msg.contains("forbidden")) {
      return if (isPrivateTorrent == true && (errorCode == 401 || msg.contains("401"))) {
        TrackerErrorClassification.TRACKER_AUTHENTICATION_REQUIRED
      } else {
        TrackerErrorClassification.HTTP_401_403
      }
    }

    // 3. HTTP 404 / unregistered (exclude Boost.Asio DNS "Host not found")
    if (errorCode == 404 ||
        HTTP_404_REGEX.containsMatchIn(msg) ||
        (msg.contains("not found") && !msg.contains("host not found")) ||
        msg.contains("unregistered")) {
      return TrackerErrorClassification.HTTP_404
    }

    // 4. HTTP 429 / rate limit
    if (errorCode == 429 ||
        HTTP_429_REGEX.containsMatchIn(msg) ||
        msg.contains("too many requests") ||
        msg.contains("rate limit") ||
        msg.contains("slow down")) {
      return TrackerErrorClassification.HTTP_429
    }

    // 5. HTTP 5xx
    if ((errorCode != null && errorCode in 500..599) ||
        HTTP_5XX_REGEX.containsMatchIn(msg) ||
        msg.contains("internal server error") ||
        msg.contains("bad gateway") ||
        msg.contains("service unavailable") ||
        msg.contains("gateway timeout")) {
      return TrackerErrorClassification.HTTP_5XX
    }

    // 6. DNS Resolution Failure
    if (msg.contains("host not found") ||
        msg.contains("unknown host") ||
        msg.contains("name or service not known") ||
        msg.contains("nodename nor servname") ||
        msg.contains("eai_noname") ||
        msg.contains("nxdomain") ||
        msg.contains("dns") ||
        msg.contains("temporary failure in name resolution") ||
        errorCode == 1) {
      return TrackerErrorClassification.DNS_RESOLUTION_FAILURE
    }

    // 7. Connection Timeout
    if (msg.contains("timed out") ||
        msg.contains("timeout") ||
        msg.contains("etimedout") ||
        msg.contains("deadline exceeded") ||
        errorCode == 110) {
      return TrackerErrorClassification.CONNECTION_TIMEOUT
    }

    // 8. Network Unreachable / Connection Refused
    if (msg.contains("network is unreachable") ||
        msg.contains("network unreachable") ||
        msg.contains("host is unreachable") ||
        msg.contains("no route to host") ||
        msg.contains("connection refused") ||
        msg.contains("enetunreach") ||
        msg.contains("ehostunreach") ||
        msg.contains("econnrefused") ||
        errorCode == 101 ||
        errorCode == 111 ||
        errorCode == 113) {
      return TrackerErrorClassification.NETWORK_UNREACHABLE
    }

    return TrackerErrorClassification.OTHER_TRACKER_ERROR
  }

  fun isAuthAccessRejected(classification: TrackerErrorClassification): Boolean =
      classification == TrackerErrorClassification.HTTP_401_403 ||
          classification == TrackerErrorClassification.TRACKER_AUTHENTICATION_REQUIRED

  fun isAccessRejected(classification: TrackerErrorClassification): Boolean =
      isAuthAccessRejected(classification)

  fun isPermanentRejection(classification: TrackerErrorClassification): Boolean =
      isAuthAccessRejected(classification) ||
          classification == TrackerErrorClassification.HTTP_404

  fun isUnreachableError(classification: TrackerErrorClassification): Boolean =
      classification == TrackerErrorClassification.NETWORK_UNREACHABLE ||
          classification == TrackerErrorClassification.DNS_RESOLUTION_FAILURE ||
          classification == TrackerErrorClassification.HTTP_404

  fun isTimeoutError(classification: TrackerErrorClassification): Boolean =
      classification == TrackerErrorClassification.CONNECTION_TIMEOUT

  fun isTransientError(classification: TrackerErrorClassification): Boolean =
      classification == TrackerErrorClassification.HTTP_429 ||
          classification == TrackerErrorClassification.HTTP_5XX ||
          classification == TrackerErrorClassification.DNS_RESOLUTION_FAILURE ||
          classification == TrackerErrorClassification.CONNECTION_TIMEOUT ||
          classification == TrackerErrorClassification.NETWORK_UNREACHABLE ||
          classification == TrackerErrorClassification.ALL_TRACKERS_FAILED ||
          classification == TrackerErrorClassification.PARTIAL_TRACKER_FAILURE ||
          classification == TrackerErrorClassification.OTHER_TRACKER_ERROR

  fun areAllTrackersAuthRejected(trackers: List<TrackerInfo>): Boolean {
    if (trackers.isEmpty()) return false
    return trackers.all {
      it.status == TrackerStatus.FAILED &&
          (it.isAuthRejected || isAuthAccessRejected(it.errorClassification))
    }
  }

  fun shouldSuppressTrackerReannounce(trackers: List<TrackerInfo>): Boolean {
    if (trackers.isEmpty()) return false
    return trackers.all {
      it.status == TrackerStatus.FAILED &&
          (it.isAuthRejected || isPermanentRejection(it.errorClassification))
    }
  }

  fun aggregateTrackerClassification(
      trackers: List<TrackerInfo>,
      connectedPeers: Int,
      connectedSeeds: Int,
      knownPeers: Int,
  ): TrackerErrorClassification {
    if (trackers.isEmpty()) {
      return if (connectedPeers == 0 && connectedSeeds == 0 && knownPeers == 0) {
        TrackerErrorClassification.NO_AVAILABLE_PEERS
      } else {
        TrackerErrorClassification.NONE
      }
    }

    val failed = trackers.filter { it.status == TrackerStatus.FAILED }
    val working = trackers.filter { it.status == TrackerStatus.WORKING }

    if (failed.size == trackers.size) {
      val authDenied =
          failed.firstOrNull {
            it.errorClassification == TrackerErrorClassification.TRACKER_AUTHENTICATION_REQUIRED ||
                it.errorClassification == TrackerErrorClassification.HTTP_401_403
          }
      if (failed.all { isAuthAccessRejected(it.errorClassification) } && authDenied != null) {
        return authDenied.errorClassification
      }
      if (failed.size == 1) {
        val single = failed.first().errorClassification
        if (single != TrackerErrorClassification.NONE) return single
      }
      return TrackerErrorClassification.ALL_TRACKERS_FAILED
    }

    if (failed.isNotEmpty()) {
      return TrackerErrorClassification.PARTIAL_TRACKER_FAILURE
    }

    if (working.isNotEmpty() && connectedPeers == 0 && connectedSeeds == 0 && knownPeers == 0) {
      return TrackerErrorClassification.NO_AVAILABLE_PEERS
    }

    return TrackerErrorClassification.NONE
  }
}
