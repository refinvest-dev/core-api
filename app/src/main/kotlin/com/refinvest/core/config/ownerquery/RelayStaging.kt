package com.refinvest.core.config.ownerquery

import java.nio.file.Path

/** Where one list relay keeps its pages, how large a page may be and how many bytes all pages may take together. */
data class RelayStaging(
    val directory: Path, val totalBytes: Long, val pageBytes: Int,
) {
    init {
        require(directory.isAbsolute && pageBytes > 0 && totalBytes >= pageBytes)
    }
}
