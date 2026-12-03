package com.irq.torrent.core.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Lightweight Bencode encoder and `.torrent` file generator.
 * Enables deterministic creation of valid single-file and multi-file `.torrent` descriptors
 * for local seeder-to-leecher testing and verification.
 */
object BencodeTorrentBuilder {

  fun encode(value: Any): ByteArray {
    val out = ByteArrayOutputStream()
    writeValue(out, value)
    return out.toByteArray()
  }

  private fun writeValue(out: ByteArrayOutputStream, value: Any) {
    when (value) {
      is Int -> writeInt(out, value.toLong())
      is Long -> writeInt(out, value)
      is String -> writeBytes(out, value.toByteArray(StandardCharsets.UTF_8))
      is ByteArray -> writeBytes(out, value)
      is List<*> -> {
        out.write('l'.code)
        value.filterNotNull().forEach { writeValue(out, it) }
        out.write('e'.code)
      }
      is Map<*, *> -> {
        out.write('d'.code)
        value.entries
            .mapNotNull { (k, v) -> if (k != null && v != null) k.toString() to v else null }
            .sortedBy { it.first }
            .forEach { (k, v) ->
              writeBytes(out, k.toByteArray(StandardCharsets.UTF_8))
              writeValue(out, v)
            }
        out.write('e'.code)
      }
      else -> throw IllegalArgumentException("Unsupported bencode type: ${value::class.java}")
    }
  }

  private fun writeInt(out: ByteArrayOutputStream, number: Long) {
    out.write('i'.code)
    out.write(number.toString().toByteArray(StandardCharsets.US_ASCII))
    out.write('e'.code)
  }

  private fun writeBytes(out: ByteArrayOutputStream, bytes: ByteArray) {
    out.write(bytes.size.toString().toByteArray(StandardCharsets.US_ASCII))
    out.write(':'.code)
    out.write(bytes)
  }

  fun createSingleFileTorrent(
      sourceFile: File,
      pieceLength: Int = 16 * 1024,
      trackers: List<String> = emptyList(),
      comment: String = "IRQ Torrent Test",
      isPrivate: Boolean = false,
  ): ByteArray {
    require(sourceFile.exists() && sourceFile.isFile) { "Source file must exist: ${sourceFile.path}" }
    val content = sourceFile.readBytes()
    val piecesOut = ByteArrayOutputStream()
    val sha1 = MessageDigest.getInstance("SHA-1")

    var offset = 0
    if (content.isEmpty()) {
      piecesOut.write(sha1.digest(ByteArray(0)))
    } else {
      while (offset < content.size) {
        val len = minOf(pieceLength, content.size - offset)
        sha1.reset()
        sha1.update(content, offset, len)
        piecesOut.write(sha1.digest())
        offset += len
      }
    }

    val info = linkedMapOf<String, Any>(
        "length" to content.size.toLong(),
        "name" to sourceFile.name,
        "piece length" to pieceLength.toLong(),
        "pieces" to piecesOut.toByteArray(),
    )
    if (isPrivate) {
      info["private"] = 1L
    }

    val root = linkedMapOf<String, Any>(
        "comment" to comment,
        "created by" to "IRQ Torrent Engine",
        "info" to info,
    )
    if (trackers.isNotEmpty()) {
      root["announce"] = trackers.first()
      root["announce-list"] = trackers.map { listOf(it) }
    }
    return encode(root)
  }

  fun createMultiFileTorrent(
      rootDir: File,
      relativeFiles: List<File>,
      pieceLength: Int = 16 * 1024,
      trackers: List<String> = emptyList(),
      isPrivate: Boolean = false,
  ): ByteArray {
    require(rootDir.exists() && rootDir.isDirectory) { "Root dir must exist: ${rootDir.path}" }
    require(relativeFiles.isNotEmpty()) { "Must include at least one file" }

    val allBytesStream = ByteArrayOutputStream()
    val fileEntries = mutableListOf<Map<String, Any>>()

    for (file in relativeFiles) {
      val bytes = file.readBytes()
      allBytesStream.write(bytes)
      val rel = file.relativeTo(rootDir).invariantSeparatorsPath
      val pathSegments = rel.split("/").filter { it.isNotBlank() }
      fileEntries.add(
          linkedMapOf(
              "length" to bytes.size.toLong(),
              "path" to pathSegments,
          )
      )
    }

    val combined = allBytesStream.toByteArray()
    val piecesOut = ByteArrayOutputStream()
    val sha1 = MessageDigest.getInstance("SHA-1")
    var offset = 0
    while (offset < combined.size) {
      val len = minOf(pieceLength, combined.size - offset)
      sha1.reset()
      sha1.update(combined, offset, len)
      piecesOut.write(sha1.digest())
      offset += len
    }

    val info = linkedMapOf<String, Any>(
        "files" to fileEntries,
        "name" to rootDir.name,
        "piece length" to pieceLength.toLong(),
        "pieces" to piecesOut.toByteArray(),
    )
    if (isPrivate) {
      info["private"] = 1L
    }

    val root = linkedMapOf<String, Any>(
        "created by" to "IRQ Torrent Engine",
        "info" to info,
    )
    if (trackers.isNotEmpty()) {
      root["announce"] = trackers.first()
      root["announce-list"] = trackers.map { listOf(it) }
    }
    return encode(root)
  }
}
