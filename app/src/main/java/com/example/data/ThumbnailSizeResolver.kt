package com.example.data

/**
 * Resolves thumbnail and preload path suffixes against the PiGallery2 server's
 * pre-generated `Media.Thumbnail.thumbnailSizes` list (e.g., `[240, 480]`).
 *
 * Requesting an exact pre-generated size lets PiGallery2 serve cached thumbnails
 * directly from disk without on-the-fly resizing or fallback mismatches.
 */
object ThumbnailSizeResolver {

    /**
     * Resolves [configuredSuffix] against [serverThumbnailSizes].
     *
     * Rules:
     * - Blank or non-numeric suffixes (e.g., `"bestFit"`, `"icon"`) are returned trimmed as-is.
     * - When [serverThumbnailSizes] is empty (older server or config not yet fetched),
     *   [configuredSuffix] is returned untouched for full backward compatibility.
     * - When [configuredSuffix] is a positive integer and [serverThumbnailSizes] is available:
     *   - Exact match -> kept as-is.
     *   - Otherwise -> picks the smallest server size `>= requested`, or the largest available
     *     server size if `requested` exceeds all configured server sizes.
     */
    fun resolveBestSuffix(
        configuredSuffix: String,
        serverThumbnailSizes: List<Int>
    ): String {
        val trimmed = configuredSuffix.trim().trim('/')
        if (trimmed.isEmpty()) return ""

        val requestedSize = trimmed.toIntOrNull()
            ?.takeIf { it > 0 }
            ?: return trimmed

        val validSizes = serverThumbnailSizes
            .asSequence()
            .filter { it > 0 }
            .distinct()
            .sorted()
            .toList()

        if (validSizes.isEmpty()) return trimmed
        if (requestedSize in validSizes) return requestedSize.toString()

        val snapped = validSizes.firstOrNull { it >= requestedSize } ?: validSizes.last()
        return snapped.toString()
    }
}
