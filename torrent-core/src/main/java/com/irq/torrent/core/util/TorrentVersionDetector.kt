package com.irq.torrent.core.util

import com.irq.torrent.core.model.TorrentSpecVersion
import java.util.Locale

/**
 * Inspects magnet URIs and raw bencoded .torrent metadata to classify BitTorrent v1, v2, or Hybrid.
 */
object TorrentVersionDetector {

  fun detectFromMagnet(magnetUri: String): TorrentSpecVersion {
    val lower = magnetUri.trim().lowercase(Locale.ROOT)
    if (!lower.startsWith("magnet:?")) return TorrentSpecVersion.UNKNOWN
    val hasV1 = lower.contains("xt=urn:btih:")
    val hasV2 = lower.contains("xt=urn:btmh:")
    return when {
      hasV1 && hasV2 -> TorrentSpecVersion.HYBRID
      hasV2 -> TorrentSpecVersion.V2
      hasV1 -> TorrentSpecVersion.V1
      else -> TorrentSpecVersion.UNKNOWN
    }
  }

  fun detectFromTorrentBytes(torrentBytes: ByteArray): TorrentSpecVersion {
    if (torrentBytes.isEmpty()) return TorrentSpecVersion.UNKNOWN
    // Fast structural bencode inspection of top-level keys inside `info` dictionary.
    // Bencoded keys appear verbatim as `<len>:<ascii_key>`:
    // v2 torrents always contain `12:meta version` (i2e) and `9:file tree`; v1 contains `6:pieces`.
    val ascii = String(torrentBytes, Charsets.ISO_8859_1)
    val hasMetaV2 = ascii.contains("12:meta versioni2e") || ascii.contains("9:file tree")
    val hasV1Pieces = ascii.contains("6:pieces")
    return when {
      hasMetaV2 && hasV1Pieces -> TorrentSpecVersion.HYBRID
      hasMetaV2 -> TorrentSpecVersion.V2
      hasV1Pieces -> TorrentSpecVersion.V1
      else -> TorrentSpecVersion.UNKNOWN
    }
  }
}
