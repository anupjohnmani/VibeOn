package com.vibeon.player.ui.videos

/**
 * A row in the Videos tab: either a standalone video or a collapsible group of episodes that belong
 * to the same series. Series rows expand inline to reveal their [Series.episodes].
 */
sealed interface VideoRow {
    /** Stable key for Lazy lists/grids. */
    val key: String

    data class Single(val model: VideoUiModel) : VideoRow {
        override val key: String get() = "v:${model.item.id}"
    }

    data class Series(
        /** Grouping key (the parsed series name, lowercased); also the expand/collapse id. */
        val id: String,
        val title: String,
        val episodes: List<VideoUiModel>,
    ) : VideoRow {
        override val key: String get() = "s:$id"
        val count: Int get() = episodes.size

        /** Representative episode used for the group's thumbnail/poster. */
        val cover: VideoUiModel get() = episodes.first()
    }
}

// Matches an episode marker (S01E02 / s1.e2 / 1x02) and captures the show-name prefix before it.
private val EPISODE_REGEX =
    Regex("""(?i)^(.*?)[\s._-]*(?:s\d{1,2}[\s._-]*e\d{1,3}|\d{1,2}x\d{1,3})""")

/**
 * Parses a series name from a filename like `Show.Name.S01E02.mkv`, or null when no episode marker
 * is present. Dots/underscores are normalized to spaces and trailing separators trimmed.
 */
internal fun seriesNameFromFilename(displayName: String): String? {
    val base = displayName.substringBeforeLast('.')
    val match = EPISODE_REGEX.find(base) ?: return null
    val name = match.groupValues[1]
        .replace(Regex("""[._]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('-', ' ')
    return name.ifBlank { null }
}

/**
 * Groups [videos] (already in display order) into [VideoRow]s. Only files carrying an episode marker
 * (SxxExx / NxNN) are ever grouped, keyed by the series name parsed from the filename. The containing
 * folder is deliberately NOT used as a grouping key: shared download folders (e.g. Download/Telegram)
 * routinely hold episodes of several different shows, which folder-based grouping would merge into
 * one meaningless group. Files without a marker — and any group with a single member — stay
 * [VideoRow.Single]. Group order follows the first member's position, so the active sort still
 * governs placement.
 */
fun groupVideosIntoRows(videos: List<VideoUiModel>): List<VideoRow> {
    data class Tag(val key: String, val title: String)

    // Assign a grouping tag only to episode-like files, keyed by the parsed series name.
    // Non-episode files are left untagged (standalone).
    val tagById = HashMap<Long, Tag>()
    for (v in videos) {
        val seriesName = seriesNameFromFilename(v.item.displayName) ?: continue
        tagById[v.item.id] = Tag("name:${seriesName.lowercase()}", seriesName)
    }

    // Only tags shared by two or more videos become collapsible series.
    val counts = HashMap<String, Int>()
    for (tag in tagById.values) counts[tag.key] = (counts[tag.key] ?: 0) + 1

    val rows = ArrayList<VideoRow>(videos.size)
    val emitted = HashSet<String>()
    for (v in videos) {
        val tag = tagById[v.item.id]
        if (tag == null || (counts[tag.key] ?: 0) < 2) {
            rows += VideoRow.Single(v)
            continue
        }
        if (!emitted.add(tag.key)) continue // group already emitted at its first member
        val episodes = videos
            .filter { tagById[it.item.id]?.key == tag.key }
            .sortedBy { it.item.displayName.lowercase() }
        rows += VideoRow.Series(id = tag.key, title = tag.title, episodes = episodes)
    }
    return rows
}
