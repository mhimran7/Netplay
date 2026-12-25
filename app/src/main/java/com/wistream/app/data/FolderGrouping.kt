package com.wistream.app.data

/**
 * Folder-first verification (v0.6.1).
 *
 * The library view stays, but grouping is verified against the
 * server's actual folder tree first and the filename second:
 *
 *   category shelf -> letter range -> show folder
 *     -> optional Season subfolder -> episode files
 *
 * Files inside one show folder are one series even when their
 * names are messy (fansub prefix, leading number, bare number,
 * generic). The season comes from the Season subfolder first,
 * the filename second. A movie title folder with several
 * quality files is one movie with several sources; a
 * collection/franchise folder whose files are different movies
 * is NOT merged into a series. Flat files with no show folder
 * fall back to filename parsing plus sibling evidence
 * (v0.5.6/v0.5.9 patterns).
 *
 * Cross-server: the same show title merges; when two different
 * known years exist for one title they stay separate series,
 * and an unknown-year copy joins the single known-year group.
 * Duplicate episode numbers become multiple sources of the
 * same episode; gaps stay gaps (no invented episodes).
 *
 * Pure Kotlin, no Android dependencies: covered by JVM tests.
 */

data class GroupItem(
    val serverId: Long,
    val path: String,
    val fileName: String
)

object FolderGrouping {

    private val yearRegex = Regex("""\b(19\d{2}|20\d{2})\b""")
    private val leadingRegex = Regex("""^(\d{1,4})\s*[-–—.\)]\s+(.+)$""")
    private val trailingRegex =
        Regex("""^(.*?)\s+-\s+(\d{1,4})(?:v\d+)?(?:\s+-\s+(.+))?$""")
    private val bareRegex = Regex("""^(\d{1,4})$""")
    private val epWordRegex =
        Regex("""(?i)\b(?:episode|ep|e)[ ._-]*(\d{1,4})\b""")
    private val noiseTailRegex = Regex(
        """(?i)(?:\s+(?:2160p|1440p|1080p|720p|480p|360p|4k|uhd|""" +
            """x264|x265|h264|h265|hevc|aac|webrip|web-dl|bluray|""" +
            """hdtv|dvdrip|10bit|multi|dual|subbed|dubbed|hdr))+$"""
    )

    private class Item(
        val item: GroupItem,
        val folders: List<String>,
        val rawSegments: List<String>,
        val parsed: ParsedName
    ) {
        val key: String get() = "${item.serverId}|${item.path}"
        var result: ParsedName = parsed
    }

    /** Folder facts for one item: where its show folder sits. */
    private class FolderInfo(
        val showIndex: Int,
        val showTitle: String,
        val showYear: Int?,
        val yearEnd: Int?,
        val yearOngoing: Boolean,
        val seasonFromFolder: Int?,
        val seriesShelf: Boolean,
        val categoryShelf: Boolean
    )

    private fun clean(raw: String): String = raw
        .replace(Regex("""\[[^\]]*\]"""), " ")
        .replace(Regex("""[._]+"""), " ")
        .replace(noiseTailRegex, "")
        .replace(Regex("""[\[\](){}]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('-', ' ')

    private fun display(raw: String): String =
        clean(raw).split(' ').filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                if (word.length <= 2 &&
                    word.all { it.isUpperCase() }
                ) {
                    word
                } else {
                    word.replaceFirstChar { it.uppercase() }
                }
            }

    /** Generic shelf / letter / year / quality folder, never a
     *  show name. Mirrors the parser's title-folder rules. */
    private fun isShelf(folder: String): Boolean {
        if (CrawlNames.isSeasonFolder(folder)) return true
        if (CategoryLogic.categoryOfSegment(folder) != null) {
            return true
        }
        val n = FilenameParser.normalize(folder)
        if (n.isBlank() || n.length == 1) return true
        if (n.all { it.isDigit() || it == ' ' }) return true
        val words = n.split(' ')
        // Letter range "n s" / "a f" / "0 9".
        if (words.size == 2 && words.all { it.length == 1 }) {
            return true
        }
        if (n in setOf(
                "movies", "movie", "english", "hindi", "bangla",
                "bengali", "urdu", "tamil", "telugu", "tv series",
                "web series", "series", "tv shows", "tv show",
                "drama series", "english movies", "hindi movies",
                "bangla movies", "english series", "hindi series",
                "bangla series", "dual audio", "latest", "new",
                "collection", "collections", "complete",
                "downloads", "video", "videos"
            )
        ) {
            return true
        }
        return n.endsWith(" movies") || n.endsWith(" series") ||
            n.endsWith(" tv series") || n.endsWith(" web series")
    }

    /**
     * Locate the show/title folder for one file: the nearest
     * non-shelf folder, preferring the folder above a Season
     * subfolder. The outermost folder alone is the server root
     * (never a show) unless it carries a TV Series marker or a
     * year, i.e. the server base itself is the title folder.
     */
    private fun folderInfo(item: Item): FolderInfo? {
        val folders = item.folders
        if (folders.isEmpty()) return null
        val seasonIndex = folders.indices.lastOrNull {
            CrawlNames.isSeasonFolder(folders[it])
        }
        val seasonFromFolder = seasonIndex?.let {
            CrawlNames.seasonOfFolder(folders[it])
        }
        val searchBelow = seasonIndex ?: folders.size
        var showIndex = -1
        for (index in searchBelow - 1 downTo 0) {
            if (!isShelf(folders[index])) {
                showIndex = index
                break
            }
        }
        if (showIndex < 0) return null
        val showFolder = folders[showIndex]
        val above = folders.subList(0, showIndex)
        val titleLike = yearRegex.containsMatchIn(showFolder) ||
            FilenameParser.normalize(showFolder)
                .contains("tv series")
        if (showIndex == 0 && seasonIndex == null && !titleLike &&
            above.isEmpty()
        ) {
            // Lone outermost folder with nothing above it is the
            // server root, not a show folder.
            return null
        }
        // Title/year from the show folder: cut "(TV Series
        // 2011–2019)", "(2016)", quality tails.
        var cut = showFolder.length
        val paren = showFolder.indexOf('(')
        if (paren > 0) cut = minOf(cut, paren)
        yearRegex.find(showFolder)?.let {
            cut = minOf(cut, it.range.first)
        }
        val title = display(showFolder.substring(0, cut))
        if (title.isBlank()) return null
        val insideParens = showFolder.substringAfter('(', "")
            .substringBefore(')', "")
        val years = yearRegex.findAll(
            if (insideParens.isNotBlank()) insideParens
            else showFolder
        ).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        val year = years.firstOrNull()
        val yearEnd = years.getOrNull(1)
            ?.takeIf { year != null && it > year }
        val ongoing = year != null && yearEnd == null &&
            Regex("""\d{4}\s*[–—-]\s*$""")
                .containsMatchIn(insideParens.trim())
        return FolderInfo(
            showIndex = showIndex,
            showTitle = title,
            showYear = year,
            yearEnd = yearEnd,
            yearOngoing = ongoing,
            seasonFromFolder = seasonFromFolder,
            seriesShelf = above.any {
                CrawlNames.isSeriesLikeName(it)
            } || FilenameParser.normalize(showFolder)
                .contains("tv series"),
            categoryShelf = above.any {
                CategoryLogic.categoryOfSegment(it) != null
            }
        )
    }

    /** Episode number carried by the filename alone, any form. */
    private fun filenameEpisode(item: Item): Int? {
        item.parsed.episode?.let { return it }
        val stem = FilenameParser.stemOf(item.item.fileName)
            .replace(Regex("""\[[^\]]*\]"""), " ")
            .trim()
        leadingRegex.find(stem)?.let {
            val ep = it.groupValues[1].toIntOrNull()
            // A 4-digit year lead ("1928 - Champagne") is a
            // year, never an episode number.
            val isYear = it.groupValues[1].length == 4 &&
                ep != null && ep in 1900..2099
            if (ep != null && ep in 1..2000 && !isYear) return ep
        }
        bareRegex.find(stem)?.let {
            val ep = it.groupValues[1].toIntOrNull()
            val isYear = it.groupValues[1].length == 4 &&
                ep != null && ep in 1900..2099
            if (!isYear) return ep
        }
        val trimmed = stem
            .replace(Regex("""(?:\s*\([^)]*\))+$"""), "")
            .replace(noiseTailRegex, "")
            .trim()
        trailingRegex.find(trimmed)?.let {
            val digits = it.groupValues[2]
            val ep = digits.toIntOrNull()
            val isYear = digits.length == 4 &&
                ep != null && ep in 1900..2099
            if (ep != null && ep in 1..2000 && !isYear) return ep
        }
        epWordRegex.find(stem)?.let {
            val ep = it.groupValues[1].toIntOrNull()
            val isYear = it.groupValues[1].length == 4 &&
                ep != null && ep in 1900..2099
            if (!isYear) return ep
        }
        return null
    }

    /** Year-led collection item: "1928 - Champagne" gives
     *  (1928, "Champagne"). The year labels the item; it is
     *  never used as an episode number. */
    private fun yearLed(item: Item): Pair<Int, String>? {
        val stem = FilenameParser.stemOf(item.item.fileName)
            .replace(Regex("""\[[^\]]*\]"""), " ")
            .trim()
        val match = leadingRegex.find(stem) ?: return null
        val year = match.groupValues[1].toIntOrNull()
            ?: return null
        if (match.groupValues[1].length != 4 ||
            year !in 1900..2099
        ) {
            return null
        }
        val title = display(
            match.groupValues[2]
                .replace(noiseTailRegex, "")
                .replace(yearRegex, " ")
        )
        return if (title.any { it.isLetter() }) {
            year to title
        } else {
            null
        }
    }

    /** Episode's own name from the filename, when it has one. */
    private fun filenameEpisodeTitle(
        item: Item,
        showTitle: String
    ): String? {
        item.parsed.episodeTitle?.let { return it }
        val stem = FilenameParser.stemOf(item.item.fileName)
            .replace(Regex("""\[[^\]]*\]"""), " ")
            .trim()
        leadingRegex.find(stem)?.let {
            val rest = clean(
                it.groupValues[2].replace(noiseTailRegex, "")
            )
            if (rest.any { c -> c.isLetter() }) return display(rest)
        }
        val trimmed = stem
            .replace(Regex("""(?:\s*\([^)]*\))+$"""), "")
            .replace(noiseTailRegex, "")
            .trim()
        trailingRegex.find(trimmed)?.groupValues?.getOrNull(3)
            ?.let {
                val rest = clean(it)
                if (rest.any { c -> c.isLetter() }) {
                    return display(rest)
                }
            }
        // A bare/generic name carries no episode title; a name
        // that is just the show title does not either.
        val cleaned = clean(stem.replace(noiseTailRegex, ""))
        val norm = FilenameParser.normalize(cleaned)
        if (norm.isBlank() ||
            norm == FilenameParser.normalize(showTitle) ||
            norm in setOf("episode", "ep", "season") ||
            bareRegex.matches(cleaned)
        ) {
            return null
        }
        return null
    }

    /**
     * Group [items] folder-first. Returns one [ParsedName] per
     * item keyed by "serverId|path".
     */
    fun group(items: List<GroupItem>): Map<String, ParsedName> {
        val all = items.map { groupItem ->
            val dir = groupItem.path.substringBeforeLast('/', "")
            val folders = CrawlNames.folderNamesOf(dir)
            Item(
                item = groupItem,
                folders = folders,
                rawSegments = dir.split('/')
                    .filter { it.isNotEmpty() },
                parsed = FilenameParser.parse(
                    groupItem.fileName, folders
                )
            )
        }

        // 1) Folder groups: same server + same show folder path.
        val folderGroups = linkedMapOf<String, MutableList<Item>>()
        val infos = mutableMapOf<String, FolderInfo>()
        for (item in all) {
            val info = folderInfo(item) ?: continue
            infos[item.key] = info
            val folderPath = item.rawSegments
                .take(info.showIndex + 1)
                .joinToString("/")
            folderGroups.getOrPut(
                "${item.item.serverId}|$folderPath"
            ) { mutableListOf() }.add(item)
        }

        for ((_, group) in folderGroups) {
            val info = infos[group.first().key] ?: continue
            decideFolderGroup(group, info)
        }

        // 2) Flat / no-show-folder files: filename parsing plus
        // sibling evidence across the whole set (v0.5.6/v0.5.9).
        val flat = all.filter { it.key !in infos }
        val candidates = flat.mapNotNull { item ->
            if (item.parsed.type == MediaType.EPISODE) {
                null
            } else {
                FilenameParser.siblingCandidate(
                    item.item.fileName, item.folders
                )?.let { item to it }
            }
        }
        for ((_, group) in candidates.groupBy {
            it.second.seriesKey
        }) {
            if (group.mapNotNull { it.second.episode }
                    .toSet().size >= 3
            ) {
                for ((item, candidate) in group) {
                    item.result = candidate
                }
            }
        }

        // 3) Cross-server merge by title (+ year when known).
        mergeAcrossServers(all)

        return all.associate { it.key to it.result }
    }

    private fun decideFolderGroup(
        group: List<Item>,
        info: FolderInfo
    ) {
        val episodeNumbers = group.map { filenameEpisode(it) }
        val numbered = episodeNumbers.filterNotNull()
        val distinctNumbers = numbered.toSet()
        val parsedEpisodes = group.count {
            it.parsed.type == MediaType.EPISODE
        }
        val hasSeasonFolder = group.any {
            infosSeason(it) != null
        }
        val distinctMovieTitles = group
            .map { FilenameParser.normalize(it.parsed.title) }
            .filter { it.isNotBlank() }
            .toSet()
        val genericNames = group.count { item ->
            val norm = FilenameParser.normalize(item.parsed.title)
            norm.isBlank() || norm in setOf("episode", "ep") ||
                bareRegex.matches(item.parsed.title.trim()) ||
                norm == FilenameParser.normalize(info.showTitle)
        }

        // Year-led filmography/collection folder: 3+
        // distinct leading years ("1925 - ...", "1928 -
        // ...") keep one playlist grouping, labelled by
        // year + title with sequential episode slots.
        val yearLedItems = group.mapNotNull { yearLed(it) }
        val isYearCollection =
            yearLedItems.map { it.first }.toSet().size >= 3
        val isSeries = when {
            isYearCollection -> true
            // A Season subfolder is proof by itself.
            hasSeasonFolder -> true
            // Already parsed as episodes (SxxExx, fansub,
            // leading number under a shelf, ...).
            parsedEpisodes > 0 &&
                parsedEpisodes >= group.size - parsedEpisodes ->
                true
            // Series/category shelf + numbered files in one
            // show folder: episodes, however messy the names.
            (info.seriesShelf || info.categoryShelf) &&
                group.size >= 2 && numbered.isNotEmpty() -> true
            // Series shelf + generic names only ("01.mkv" style
            // without numbers the parser could prove).
            info.seriesShelf && group.size >= 2 &&
                genericNames == group.size -> true
            // Sibling evidence anywhere: same folder, 3+
            // distinct episode numbers.
            distinctNumbers.size >= 3 -> true
            // Same base title repeating with episode numbers.
            group.size >= 2 && numbered.size >= 2 &&
                distinctMovieTitles.size == 1 -> true
            else -> false
        }

        if (!isSeries) {
            // Movie folder: quality variants of one title merge
            // through the parsed key; a franchise/collection
            // folder keeps its different movies separate. A
            // single file takes the folder title/year when the
            // filename title is generic.
            for (item in group) {
                if (item.parsed.type == MediaType.EPISODE) {
                    continue
                }
                val norm = FilenameParser.normalize(
                    item.parsed.title
                )
                val generic = norm.isBlank() ||
                    bareRegex.matches(item.parsed.title.trim())
                if (generic || group.size == 1 &&
                    FilenameParser.normalize(info.showTitle) ==
                    norm
                ) {
                    val year = info.showYear ?: item.parsed.year
                    item.result = item.parsed.copy(
                        title = info.showTitle,
                        year = year,
                        mediaKey = "movie|" +
                            FilenameParser.normalize(info.showTitle) +
                            "|${year ?: 0}"
                    )
                }
            }
            return
        }

        // Series: show folder is the title, season subfolder
        // wins over the filename, episode number from the
        // filename; unnumbered files are listed after the
        // numbered ones in filename order (no invented gaps
        // are filled, duplicates share one episode row).
        val norm = FilenameParser.normalize(info.showTitle)
        val usedBySeason = mutableMapOf<Int, MutableSet<Int>>()
        val assignments = mutableMapOf<String, Pair<Int, Int>>()
        for (item in group) {
            val season = infosSeason(item)
                ?: item.parsed.season ?: 1
            val episode = filenameEpisode(item)
            if (episode != null) {
                assignments[item.key] = season to episode
                usedBySeason.getOrPut(season) { mutableSetOf() }
                    .add(episode)
            }
        }
        val unnumbered = group
            .filter { it.key !in assignments }
            .sortedWith(
                compareBy<Item> {
                    yearLed(it)?.first ?: Int.MAX_VALUE
                }.thenBy { it.item.fileName.lowercase() }
            )
        for (item in unnumbered) {
            val season = infosSeason(item)
                ?: item.parsed.season ?: 1
            val used = usedBySeason.getOrPut(season) {
                mutableSetOf()
            }
            var next = (used.maxOrNull() ?: 0) + 1
            while (next in used) next++
            used.add(next)
            assignments[item.key] = season to next
        }
        for (item in group) {
            val (season, episode) = assignments[item.key]
                ?: (1 to 1)
            item.result = ParsedName(
                title = info.showTitle,
                // Year-led items carry their year in the
                // episode label; the series year stays the
                // folder's, so cross-server merge does not
                // split the collection by item year.
                year = if (yearLed(item) != null) {
                    info.showYear
                } else {
                    info.showYear ?: item.parsed.year
                },
                yearEnd = info.yearEnd ?: item.parsed.yearEnd,
                yearOngoing = info.yearOngoing ||
                    item.parsed.yearOngoing,
                quality = item.parsed.quality,
                qualityRank = item.parsed.qualityRank,
                type = MediaType.EPISODE,
                season = season,
                episode = episode,
                mediaKey = "series|$norm|s${season}e$episode",
                seriesKey = "series|$norm",
                episodeTitle = yearLed(item)?.let {
                    "${it.first} · ${it.second}"
                } ?: filenameEpisodeTitle(
                    item, info.showTitle
                )
            )
        }
    }

    private fun infosSeason(item: Item): Int? =
        item.folders.asReversed()
            .firstNotNullOfOrNull { CrawlNames.seasonOfFolder(it) }

    /**
     * Same title on several servers is one title. Series with
     * two different known years stay separate (remakes); an
     * unknown-year copy joins the single known-year group.
     * Movies likewise merge an unknown-year copy into the
     * single known-year title.
     */
    private fun mergeAcrossServers(all: List<Item>) {
        // Series year disambiguation.
        val seriesByTitle = all
            .filter { it.result.type == MediaType.EPISODE }
            .groupBy {
                FilenameParser.normalize(it.result.title)
            }
        for ((norm, group) in seriesByTitle) {
            val years = group.mapNotNull { it.result.year }
                .toSet()
            if (years.size <= 1) {
                val year = years.firstOrNull()
                if (year != null) {
                    for (item in group) {
                        if (item.result.year == null) {
                            item.result = item.result.copy(
                                year = year
                            )
                        }
                    }
                }
                continue
            }
            for (item in group) {
                val year = item.result.year ?: continue
                val seriesKey = "series|$norm|$year"
                item.result = item.result.copy(
                    seriesKey = seriesKey,
                    mediaKey = "$seriesKey|s${item.result.season}" +
                        "e${item.result.episode}"
                )
            }
        }
        // Movie unknown-year merge.
        val moviesByTitle = all
            .filter { it.result.type == MediaType.MOVIE }
            .groupBy {
                FilenameParser.normalize(it.result.title)
            }
        for ((norm, group) in moviesByTitle) {
            val years = group.mapNotNull { it.result.year }
                .toSet()
            if (years.size != 1) continue
            val year = years.first()
            for (item in group) {
                if (item.result.year == null) {
                    item.result = item.result.copy(
                        year = year,
                        mediaKey = "movie|$norm|$year"
                    )
                }
            }
        }
    }
}
