package com.irq.torrent.core.util

import java.io.File

/**
 * Prevents path traversal (`..`), absolute paths, Windows drive prefixes, null bytes,
 * and symlink/canonical escape outside the intended save root directory.
 */
object PathSanitizer {

  fun sanitizeRelativePath(rawPath: String): Result<String> = runCatching {
    require(!rawPath.contains('\u0000')) { "Null byte in path" }
    val normalized = rawPath.replace('\\', '/').trim()
    require(normalized.isNotEmpty()) { "Empty path" }
    require(!normalized.startsWith("/")) { "Absolute path rejected: $rawPath" }
    require(!(normalized.length >= 2 && normalized[1] == ':')) {
      "Drive prefix rejected: $rawPath"
    }

    val cleanSegments = mutableListOf<String>()
    for (segment in normalized.split('/')) {
      if (segment.isEmpty() || segment == ".") continue
      require(segment != "..") { "Path traversal segment '..' rejected: $rawPath" }
      require(!segment.any { it.code < 32 }) { "Control character rejected in path: $rawPath" }
      cleanSegments.add(segment)
    }

    require(cleanSegments.isNotEmpty()) { "No valid path segments in: $rawPath" }
    cleanSegments.joinToString("/")
  }

  fun resolveSafely(baseDir: File, rawRelativePath: String): Result<File> = runCatching {
    val cleanRel = sanitizeRelativePath(rawRelativePath).getOrThrow()
    val canonicalBase = baseDir.canonicalFile
    val target = File(canonicalBase, cleanRel)
    val canonicalTarget = target.canonicalFile
    val basePathWithSep =
        if (canonicalBase.path.endsWith(File.separator)) canonicalBase.path
        else canonicalBase.path + File.separator
    require(
        canonicalTarget.path == canonicalBase.path ||
            canonicalTarget.path.startsWith(basePathWithSep)
    ) {
      "Resolved path escapes save directory: $rawRelativePath"
    }
    target
  }
}
