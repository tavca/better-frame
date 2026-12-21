package io.github.tavca.betterframe.slideshow

import io.github.tavca.betterframe.data.PlayRow

object Playable {
    /**
     * The rows the slideshow may show: downloaded files that still exist, and videos only where
     * the album (or, by default, the global setting) includes them.
     */
    fun filter(rows: List<PlayRow>, includeVideosGlobal: Boolean, exists: (String) -> Boolean): List<PlayRow> =
        rows.filter { row ->
            (!row.media.isVideo || row.albumVideoMode.includeVideos(includeVideosGlobal)) &&
                row.media.localPath?.let(exists) == true
        }
}
