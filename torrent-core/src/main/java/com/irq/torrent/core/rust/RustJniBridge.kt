package com.irq.torrent.core.rust

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

@Serializable
data class RustEnvelope<T>(
    val ok: Boolean = false,
    val data: T? = null,
    val error: String? = null,
)

@Serializable
data class RustSessionConfigDto(
    @SerialName("persistence_dir") val persistenceDir: String,
    @SerialName("download_limit_kb") val downloadLimitKb: Int,
    @SerialName("upload_limit_kb") val uploadLimitKb: Int,
    @SerialName("max_connections") val maxConnections: Int,
    @SerialName("max_active_downloads") val maxActiveDownloads: Int,
    @SerialName("dht_enabled") val dhtEnabled: Boolean,
    @SerialName("pex_enabled") val pexEnabled: Boolean,
    @SerialName("lsd_enabled") val lsdEnabled: Boolean,
    @SerialName("utp_enabled") val utpEnabled: Boolean,
    @SerialName("tcp_enabled") val tcpEnabled: Boolean,
    @SerialName("ipv6_enabled") val ipv6Enabled: Boolean,
    @SerialName("stop_seeding_on_complete") val stopSeedingOnComplete: Boolean,
    @SerialName("listen_port_start") val listenPortStart: Int,
    @SerialName("listen_port_end") val listenPortEnd: Int,
)

@Serializable
data class RustAddTorrentRequestDto(
    @SerialName("info_hash") val infoHash: String,
    val name: String,
    @SerialName("magnet_uri") val magnetUri: String? = null,
    @SerialName("torrent_bytes_base64") val torrentBytesHex: String? = null,
    @SerialName("save_directory_path") val saveDirectoryPath: String,
    @SerialName("selected_file_indices") val selectedFileIndices: List<Int> = emptyList(),
    @SerialName("start_paused") val startPaused: Boolean = false,
    @SerialName("stop_seeding_on_complete") val stopSeedingOnComplete: Boolean = true,
)

@Serializable
data class RustTorrentFileDto(
    val index: Int,
    val path: String,
    val name: String,
    val size: Long,
    @SerialName("downloaded_bytes") val downloadedBytes: Long = 0L,
    val included: Boolean = true,
)

@Serializable
data class RustMetadataPreviewDto(
    @SerialName("info_hash") val infoHash: String,
    val name: String,
    @SerialName("total_size") val totalSize: Long,
    val files: List<RustTorrentFileDto> = emptyList(),
    val trackers: List<String> = emptyList(),
    @SerialName("magnet_uri") val magnetUri: String? = null,
)

@Serializable
data class RustTorrentSnapshotDto(
    @SerialName("info_hash") val infoHash: String,
    val name: String,
    val status: String,
    @SerialName("stall_reason") val stallReason: String = "NONE",
    val progress: Float = 0f,
    @SerialName("total_size") val totalSize: Long = 0L,
    @SerialName("downloaded_bytes") val downloadedBytes: Long = 0L,
    @SerialName("uploaded_bytes") val uploadedBytes: Long = 0L,
    @SerialName("download_speed_bps") val downloadSpeedBps: Long = 0L,
    @SerialName("upload_speed_bps") val uploadSpeedBps: Long = 0L,
    @SerialName("eta_seconds") val etaSeconds: Long = -1L,
    val seeds: Int = 0,
    val peers: Int = 0,
    @SerialName("total_seeds") val totalSeeds: Int = 0,
    @SerialName("total_peers") val totalPeers: Int = 0,
    @SerialName("completed_pieces") val completedPieces: Int = 0,
    @SerialName("total_pieces") val totalPieces: Int = 0,
    val files: List<RustTorrentFileDto> = emptyList(),
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("reconnect_attempts") val reconnectAttempts: Int = 0,
)

@Serializable
data class RustSessionHealthDto(
    @SerialName("is_running") val isRunning: Boolean = false,
    @SerialName("is_dht_running") val isDhtRunning: Boolean = false,
    @SerialName("dht_nodes") val dhtNodes: Long = 0L,
    @SerialName("total_download_rate_bps") val totalDownloadRateBps: Long = 0L,
    @SerialName("total_upload_rate_bps") val totalUploadRateBps: Long = 0L,
    @SerialName("listen_port") val listenPort: Int = 0,
    @SerialName("listen_interfaces") val listenInterfaces: String = "",
    @SerialName("ipv6_enabled") val ipv6Enabled: Boolean = true,
)

/**
 * Safe JNI gateway to `libirq_engine.so` (Rust librqbit 9.1.0 + Tokio + Rustls).
 * Gracefully detects library availability so devices/builds without the NDK `.so`
 * automatically fall back to legacy `LibTorrent4jEngine` without crashing.
 */
object RustJniBridge {

  val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  private val libraryLoaded: Boolean by lazy {
    runCatching {
      System.loadLibrary("irq_engine")
      true
    }.getOrElse { false }
  }

  fun isAvailable(): Boolean = libraryLoaded

  fun initSession(config: RustSessionConfigDto): Result<RustSessionHealthDto> =
      callWrapped {
        val raw = nativeInitSession(json.encodeToString(config))
        decodeEnvelope<RustSessionHealthDto>(raw)
      }

  fun stopSession(): Result<Boolean> =
      callWrapped {
        decodeEnvelope<Boolean>(nativeStopSession())
      }

  fun parseMetadata(source: String, torrentBytes: ByteArray?): Result<RustMetadataPreviewDto> =
      callWrapped {
        val hex = torrentBytes?.joinToString("") { "%02x".format(it) } ?: ""
        decodeEnvelope<RustMetadataPreviewDto>(nativeParseMetadata(source, hex))
      }

  fun addTorrent(request: RustAddTorrentRequestDto): Result<String> =
      callWrapped {
        decodeEnvelope<String>(nativeAddTorrent(json.encodeToString(request)))
      }

  fun pauseTorrent(infoHash: String): Result<Boolean> =
      callWrapped { decodeEnvelope(nativePauseTorrent(infoHash)) }

  fun resumeTorrent(infoHash: String): Result<Boolean> =
      callWrapped { decodeEnvelope(nativeResumeTorrent(infoHash)) }

  fun removeTorrent(infoHash: String, deleteFiles: Boolean): Result<Boolean> =
      callWrapped { decodeEnvelope(nativeRemoveTorrent(infoHash, deleteFiles)) }

  fun getAllSnapshots(): Result<List<RustTorrentSnapshotDto>> =
      callWrapped { decodeEnvelope(nativeGetAllSnapshots()) }

  fun getSessionHealth(): Result<RustSessionHealthDto> =
      callWrapped { decodeEnvelope(nativeGetSessionHealth()) }

  fun setNetworkAvailable(available: Boolean): Result<Boolean> =
      callWrapped { decodeEnvelope(nativeSetNetworkAvailable(available)) }

  private inline fun <T> callWrapped(block: () -> T): Result<T> {
    if (!isAvailable()) {
      return Result.failure(IllegalStateException("Native Rust library libirq_engine.so is not loaded"))
    }
    return runCatching { block() }
  }

  private inline fun <reified T> decodeEnvelope(rawJson: String): T {
    val envelope = json.decodeFromString<RustEnvelope<JsonElement>>(rawJson)
    if (!envelope.ok || envelope.data == null) {
      throw IllegalStateException(envelope.error ?: "Unknown native Rust engine error")
    }
    return json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), envelope.data)
  }

  @JvmStatic private external fun nativeGetVersion(): String

  @JvmStatic private external fun nativeInitSession(configJson: String): String

  @JvmStatic private external fun nativeStopSession(): String

  @JvmStatic private external fun nativeParseMetadata(source: String, torrentHex: String): String

  @JvmStatic private external fun nativeAddTorrent(requestJson: String): String

  @JvmStatic private external fun nativePauseTorrent(infoHash: String): String

  @JvmStatic private external fun nativeResumeTorrent(infoHash: String): String

  @JvmStatic private external fun nativeRemoveTorrent(infoHash: String, deleteFiles: Boolean): String

  @JvmStatic private external fun nativeGetAllSnapshots(): String

  @JvmStatic private external fun nativeGetSessionHealth(): String

  @JvmStatic private external fun nativeSetNetworkAvailable(available: Boolean): String
}
