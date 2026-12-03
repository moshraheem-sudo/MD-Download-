package com.irq.torrent.core.tracker

import com.irq.torrent.core.model.SourceAvailabilityStatus
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TrackerErrorClassification
import com.irq.torrent.core.model.TrackerInfo
import com.irq.torrent.core.model.TrackerStatus

data class SourceAvailabilityInput(
    val torrentStatus: TorrentStatus,
    val metadataReceived: Boolean,
    val isPrivateTorrent: Boolean?,
    val downloadedBytes: Long,
    val downloadSpeedBytesPerSec: Long,
    val connectedPeers: Int,
    val connectedSeeds: Int,
    val knownPeers: Int,
    val trackers: List<TrackerInfo>,
    val sessionDhtEnabled: Boolean,
    val sessionDhtRunning: Boolean,
    val sessionDhtNodes: Long,
    val effectiveDhtEnabled: Boolean?,
    val effectivePexEnabled: Boolean?,
    val effectiveLsdEnabled: Boolean?,
    val networkConnected: Boolean,
)

data class SourceAvailabilityAssessment(
    val status: SourceAvailabilityStatus,
    val isPrivateTorrent: Boolean?,
    val authorizedTrackerRequired: Boolean?,
    val effectiveDhtEnabled: Boolean?,
    val effectivePexEnabled: Boolean?,
    val effectiveLsdEnabled: Boolean?,
    val trackerErrorClassification: TrackerErrorClassification,
    val nextAnnounceSec: Long?,
    val minIntervalSec: Long?,
    val canRetryTracker: Boolean,
)

/**
 * Source Availability Engine:
 * Distinguishes metadata availability, tracker health, session DHT activity,
 * per-torrent effective discovery flags, access rejection, and network reachability.
 * Unavailable metrics remain `null` rather than using fabricated fallback values.
 */
object SourceAvailabilityEngine {

  fun assess(input: SourceAvailabilityInput): SourceAvailabilityAssessment {
    val isPrivate = input.isPrivateTorrent
    val authorizedTrackerRequired: Boolean? =
        when (isPrivate) {
          true -> true
          false -> false
          null -> null
        }

    val effectiveDht =
        if (isPrivate == true) false
        else input.effectiveDhtEnabled
    val effectivePex =
        if (isPrivate == true) false
        else input.effectivePexEnabled
    val effectiveLsd =
        if (isPrivate == true) false
        else input.effectiveLsdEnabled

    val aggregateClassification =
        TrackerIntelligenceEngine.aggregateTrackerClassification(
            trackers = input.trackers,
            connectedPeers = input.connectedPeers,
            connectedSeeds = input.connectedSeeds,
            knownPeers = input.knownPeers,
        )

    val allAuthRejected = TrackerIntelligenceEngine.areAllTrackersAuthRejected(input.trackers)
    val allPermanentlySuppressed =
        TrackerIntelligenceEngine.shouldSuppressTrackerReannounce(input.trackers)
    val anyAuthRejected =
        input.trackers.any {
          it.status == TrackerStatus.FAILED &&
              (it.isAuthRejected ||
                  TrackerIntelligenceEngine.isAuthAccessRejected(it.errorClassification))
        }
    val allTrackersFailed =
        input.trackers.isNotEmpty() && input.trackers.all { it.status == TrackerStatus.FAILED }

    val nextAnnounceSec: Long? =
        if (input.trackers.isEmpty()) {
          null
        } else {
          input.trackers.map { it.nextAnnounceSec }.filter { it > 0L }.minOrNull()
        }

    val minIntervalSec: Long? =
        if (input.trackers.isEmpty()) {
          null
        } else {
          input.trackers.map { it.minAnnounceSec }.filter { it > 0L }.maxOrNull()
        }

    val status =
        when {
          input.torrentStatus == TorrentStatus.COMPLETED ||
              input.torrentStatus == TorrentStatus.SEEDING ->
              SourceAvailabilityStatus.COMPLETED
          !input.networkConnected ||
              input.torrentStatus == TorrentStatus.WAITING_FOR_NETWORK ->
              SourceAvailabilityStatus.NETWORK_UNAVAILABLE
          allAuthRejected || (isPrivate == true && anyAuthRejected) ->
              SourceAvailabilityStatus.TRACKER_ACCESS_DENIED
          isPrivate == true && (input.trackers.isEmpty() || allTrackersFailed) ->
              SourceAvailabilityStatus.PRIVATE_ACCESS_REQUIRED
          input.metadataReceived &&
              (input.torrentStatus == TorrentStatus.PAUSED ||
                  input.torrentStatus == TorrentStatus.QUEUED) &&
              input.downloadedBytes == 0L &&
              input.downloadSpeedBytesPerSec == 0L ->
              SourceAvailabilityStatus.METADATA_READY_AWAITING_START
          input.connectedPeers > 0 ||
              input.connectedSeeds > 0 ||
              input.downloadSpeedBytesPerSec > 0L ->
              SourceAvailabilityStatus.SOURCES_AVAILABLE
          allTrackersFailed &&
              (effectiveDht != true || !input.sessionDhtRunning || input.sessionDhtNodes == 0L) ->
              SourceAvailabilityStatus.ALL_TRACKERS_UNAVAILABLE
          allTrackersFailed && input.knownPeers == 0 ->
              SourceAvailabilityStatus.ALL_TRACKERS_UNAVAILABLE
          input.torrentStatus == TorrentStatus.WAITING_FOR_PEERS ||
              input.torrentStatus == TorrentStatus.STALLED ->
              SourceAvailabilityStatus.NO_AVAILABLE_SOURCES
          else -> SourceAvailabilityStatus.SEARCHING_SOURCES
        }

    val canRetryTracker =
        !allPermanentlySuppressed &&
            !allAuthRejected &&
            input.torrentStatus != TorrentStatus.PAUSED &&
            input.torrentStatus != TorrentStatus.COMPLETED &&
            input.torrentStatus != TorrentStatus.SEEDING &&
            input.networkConnected

    return SourceAvailabilityAssessment(
        status = status,
        isPrivateTorrent = isPrivate,
        authorizedTrackerRequired = authorizedTrackerRequired,
        effectiveDhtEnabled = effectiveDht,
        effectivePexEnabled = effectivePex,
        effectiveLsdEnabled = effectiveLsd,
        trackerErrorClassification = aggregateClassification,
        nextAnnounceSec = nextAnnounceSec,
        minIntervalSec = minIntervalSec,
        canRetryTracker = canRetryTracker,
    )
  }
}
