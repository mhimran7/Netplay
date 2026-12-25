package com.wistream.app.data

/**
 * Pure filename parsing and source ordering. No Android dependencies,
 * so every function here is covered by plain JVM unit tests.
 */

enum class MediaType { MOVIE, EPISODE }

data class ParsedName(
    val title: String,
    val year: Int?,
    /** End year for a series range like "(TV Series 2018–2024)". */
    val yearEnd: Int? = null,
    /** True for "(TV Series 2018–)": started, no end year given. */
    val yearOngoing: Boolean = false,
    val quality: String,
    val qualityRank: Int,
    val type: MediaType,
    val season: Int?,
    val episode: Int?,
    /** Stable identity used to merge the same title across servers. */
    val mediaKey: String,
    /** Identity of the series as a whole (episodes only). */
    val seriesKey: String?,
    /** Episode's own name when the file carries one
     *  ("40 - My Fair Lady Zorro"), for the episode row. */
    val episodeTitle: String? = null
)

object FilenameParser {

    // Single source of truth: MediaContainers (routing
    // table). Legacy containers (rm/rmvb/asf/vob/ogv...)
    // are scanned now that the FFmpeg demuxer opens them.
    val videoExtensions = MediaContainers.scannedExtensions

    val subtitleExtensions = setOf("srt", "vtt", "ass", "ssa", "sub")

    private val episodeRegex = Regex("""(?i)\bS(\d{1,2})[ ._-]?E(\d{1,3})\b""")
    private val episodeAltRegex = Regex("""\b(\d{1,2})x(\d{2,3})\b""")
    private val episodeWordRegex =
        Regex("""(?i)\b(?:episode|ep)[ ._-]*(\d{1,3})\b""")
    private val episodeOnlyRegex = Regex("""(?i)(?:^|[ ._-])E(\d{1,3})(?=$|[ ._-])""")
    private val bareNumberRegex = Regex("""^(\d{1,3})$""")
    private val seasonWordRegex =
        Regex("""(?i)\bseason[ ._-]*(\d{1,2})\b""")
    // Fansub episode forms (v0.5.6): "[Group] Title - 09",
    // "HorribleSubs Title - 09", "Title - 01 - Ep Name",
    // "Title - 105" (absolute numbering), "Title EP09", "#09".
    private val bracketGroupRegex = Regex("""^\[([^\]]{1,40})\]\s*""")
    private val knownFansubRegex = Regex(
        """(?i)^(horriblesubs|erai[- ]raws|subsplease|ahq|judas|""" +
            """ember|lostyears|toonshub|anime[ ]time|commie|""" +
            """damedesuyo|gogoanime|animepahe|ohys[- ]raws|""" +
            """leopard[- ]raws|puya|kawaiika|smol|mtbb|asenshi)""" +
            """(?:\s+|\s*-\s+)"""
    )
    private val epStrongRegex =
        Regex("""(?i)(?:\bep|#)[ ._-]*(\d{1,4})\b""")
    private val trailingEpisodeRegex = Regex(
        """^(.*?)\s+-\s+(\d{1,4})(?:v\d+)?(?:\s+-\s+(.+))?$"""
    )
    // Leading episode number (v0.5.9): "40 - My Fair Lady Zorro",
    // "098 - Child Psychology", "01. Episode Name", "01) Name".
    // The separator is required, so "12 Angry Men", "50 First
    // Dates" and "2001 A Space Odyssey" never match.
    private val leadingEpisodeRegex = Regex(
        """^(\d{1,4})\s*[-–—.\)]\s+(.+)$"""
    )
    private val trailingNoiseRegex = Regex(
        """(?i)(?:\s+(?:2160p|1440p|1080p|720p|480p|360p|4k|uhd|""" +
            """x264|x265|h264|h265|hevc|avc|aac|ac3|webrip|web-dl|""" +
            """bluray|brrip|bdrip|hdtv|dvdrip|10bit|multi|dual|""" +
            """subbed|dubbed|hdr))+$"""
    )
    private val yearRegex = Regex("""\b(19\d{2}|20\d{2})\b""")
    private val seriesFolderRegex = Regex(
        """(?i)^(.*?)\s*\(\s*TV\s+(?:Mini\s+)?Series\b[^)]*\)\s*(.*)$"""
    )

    private val qualityPatterns = listOf(
        Regex("""(?i)\b(2160p|4k|uhd)\b""") to ("4K" to 5),
        Regex("""(?i)\b1440p\b""") to ("1440p" to 4),
        Regex("""(?i)\b1080p\b""") to ("1080p" to 3),
        Regex("""(?i)\b720p\b""") to ("720p" to 2),
        Regex("""(?i)\b(480p|360p)\b""") to ("480p" to 1)
    )

    // Release-group / encoding noise that is never part of a title.
    private val noiseWords = setOf(
        "bluray", "blu-ray", "brrip", "bdrip", "webrip", "web-dl", "webdl",
        "hdtv", "dvdrip", "hdrip", "x264", "x265", "h264", "h265", "hevc",
        "avc", "aac", "ac3", "dts", "dd5", "ddp5", "atmos", "truehd",
        "remux", "proper", "repack", "extended", "uncut", "internal",
        "limited", "multi", "dual", "audio", "subs", "subbed", "dubbed",
        "hdr", "hdr10", "dv", "10bit", "amzn", "nf", "dsnp", "hmax",
        "2160p", "1440p", "1080p", "720p", "480p", "360p", "4k", "uhd"
    )

    fun extensionOf(fileName: String): String =
        fileName.substringAfterLast('.', "").lowercase()

    fun isVideo(fileName: String): Boolean = extensionOf(fileName) in videoExtensions

    fun isSubtitle(fileName: String): Boolean = extensionOf(fileName) in subtitleExtensions

    fun stemOf(fileName: String): String = fileName.substringBeforeLast('.')

    /** Lowercase, punctuation-free form used for keys and search. */
    fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
            .replace(Regex("""\s+"""), " ")

    private data class FolderFacts(
        val title: String,
        val year: Int?,
        val yearEnd: Int?,
        val yearOngoing: Boolean,
        val qualitySuffix: String
    )

    /**
     * Series facts carried by parent folders, e.g.
     * "Harbor Lights (TV Series 2011–2019) 720p" / "Season 1".
     * Returns the facts from the nearest folder that carries a
     * TV Series marker, or null. Year range comes only from the
     * marker parentheses: "(TV Series 2018–2024)" is a range,
     * "(TV Series 2018–)" is ongoing, "(TV Series 2018)" is one
     * year. Nothing is invented beyond what the folder states.
     */
    private fun seriesFolderFacts(
        parentFolders: List<String>
    ): FolderFacts? {
        for (folder in parentFolders.asReversed()) {
            val match = seriesFolderRegex.find(folder.trim()) ?: continue
            val title = cleanTitle(match.groupValues[1])
            if (title.isBlank()) continue
            val insideParens = folder.substringAfter('(', "")
                .substringBefore(')', "")
            val years = yearRegex.findAll(insideParens)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
            val year = years.firstOrNull()
            val yearEnd = years.getOrNull(1)
                ?.takeIf { year != null && it > year }
            val ongoing = year != null && yearEnd == null &&
                Regex("""\d{4}\s*[–—-]\s*$""")
                    .containsMatchIn(insideParens.trim())
            return FolderFacts(
                title = title,
                year = year,
                yearEnd = yearEnd,
                yearOngoing = ongoing,
                qualitySuffix = match.groupValues[2]
            )
        }
        return null
    }

    private fun cleanTitle(raw: String): String = raw
        .replace(Regex("""[._]+"""), " ")
        .replace(Regex("""[\[\](){}]"""), " ")
        .split(Regex("""\s+"""))
        .filter { it.isNotBlank() && it.lowercase() !in noiseWords }
        .joinToString(" ")
        .trim()
        .trim('-', ' ')

    /**
     * Title carried by the nearest title folder, for episode
     * files whose own name is generic ("E01.mkv", "Episode 3.mkv",
     * "03.mkv"). Season folders, category shelves and generic
     * shelves ("TV Series", "Movies", "K", "2024") are skipped;
     * year/quality tails are cut. Without this, every show's
     * "E01" merged into one bogus series.
     */
    private fun titleFolderOf(parentFolders: List<String>): String? =
        titleFolderIndexed(parentFolders)?.first

    /**
     * Nearest title folder plus its depth index. The index
     * matters for leading-number episodes: a show folder has
     * shelves above it, while the outermost folder is usually
     * the server root ("DHAKA-FLIX-10"), never a show name.
     */
    private fun titleFolderIndexed(
        parentFolders: List<String>
    ): Pair<String, Int>? {
        for (index in parentFolders.indices.reversed()) {
            val folder = parentFolders[index]
            if (CrawlNames.isSeasonFolder(folder)) continue
            if (CategoryLogic.categoryOfSegment(folder) != null) {
                continue
            }
            val n = normalize(folder)
            if (n.isBlank() || n.length == 1) continue
            if (n in setOf(
                    "movies", "movie", "english", "hindi", "bangla",
                    "bengali", "urdu", "tv series", "web series",
                    "series", "tv shows", "tv show", "drama series",
                    "english movies", "hindi movies", "bangla movies"
                )
            ) {
                continue
            }
            if (n.endsWith(" movies") || n.endsWith(" series")) {
                continue
            }
            if (n.all { it.isDigit() || it == ' ' }) continue
            var cut = folder.length
            yearRegex.find(folder)?.let {
                cut = minOf(cut, it.range.first)
            }
            for ((regex, _) in qualityPatterns) {
                regex.find(folder)?.let {
                    cut = minOf(cut, it.range.first)
                }
            }
            val title = cleanTitle(folder.substring(0, cut))
            if (title.isNotBlank()) return title to index
        }
        return null
    }

    private fun qualityOf(text: String): Pair<String, Int>? {
        for ((regex, value) in qualityPatterns) {
            if (regex.containsMatchIn(text)) return value
        }
        return null
    }

    /**
     * Parse one video file. [parentFolders] are the decoded folder
     * names above the file, outermost first; they supply the series
     * title/season when the filename alone does not ("E01.mkv"
     * inside "Harbor Lights (TV Series 2011–2019)"/"Season 1").
     */
    fun parse(
        fileName: String,
        parentFolders: List<String> = emptyList()
    ): ParsedName = parseInternal(fileName, parentFolders, false)

    /**
     * Trailing "- NN" episode candidate even without fansub /
     * category proof, for sibling-evidence grouping: when the
     * same base title repeats with 3+ different episode numbers
     * in one library/batch, the group is a series. Only
     * zero-padded / absolute numbers (2-4 digits) qualify, so
     * "John Wick - 4" style sequels never promote. Null when
     * the name has no such candidate or already parses as an
     * episode/movie for other reasons.
     */
    fun siblingCandidate(
        fileName: String,
        parentFolders: List<String> = emptyList()
    ): ParsedName? {
        if (parse(fileName, parentFolders).type ==
            MediaType.EPISODE
        ) {
            return null
        }
        // Leading-number candidate (v0.5.9): "40 - Episode Name"
        // inside a show folder on a generic shelf. Grouping
        // still needs 3+ distinct numbers for the same show,
        // so a lone numbered movie in its own folder is safe.
        if (leadingEpisodeRegex.containsMatchIn(
                stemOf(fileName).trim()
            )
        ) {
            val forced = parseInternal(
                fileName, parentFolders, true
            )
            if (forced.type == MediaType.EPISODE) return forced
        }
        val trimmed = stemOf(fileName)
            .replace(bracketGroupRegex, "")
            .replace(Regex("""\[[^\]]*\]"""), " ")
            .trim()
            .replace(Regex("""(?:\s*\([^)]*\))+$"""), "")
            .replace(trailingNoiseRegex, "")
            .trim()
        val digits = trailingEpisodeRegex.find(trimmed)
            ?.groupValues?.get(2) ?: return null
        if (digits.length < 2) return null
        val forced = parseInternal(fileName, parentFolders, true)
        return forced.takeIf { it.type == MediaType.EPISODE }
    }

    private fun parseInternal(
        fileName: String,
        parentFolders: List<String>,
        forceTrailingEpisode: Boolean
    ): ParsedName {
        var stem = stemOf(fileName)
        // Fansub group prefix is never part of the title:
        // "[HorribleSubs] Title - 09" / "AHQ Title - 01".
        var fansub = false
        bracketGroupRegex.find(stem)?.let {
            fansub = true
            stem = stem.substring(it.range.last + 1).trim()
        }
        if (!fansub) {
            knownFansubRegex.find(stem)?.let {
                fansub = true
                stem = stem.substring(it.range.last + 1).trim()
            }
        }
        val folderFacts = seriesFolderFacts(parentFolders)
        val seasonFromFolder = parentFolders.asReversed()
            .firstNotNullOfOrNull { CrawlNames.seasonOfFolder(it) }
        // A series tree is proven by a TV Series title folder, a
        // Season folder, a series shelf ("TV Series", "Web
        // Series", "Drama Series") or a category shelf (Anime /
        // K-Drama / Cartoon): episode numbering under any of
        // those means series even without SxxExx. A plain Movies
        // shelf proves nothing, so numbered movies stay movies.
        val inSeriesTree = folderFacts != null ||
            seasonFromFolder != null ||
            parentFolders.any { CrawlNames.isSeriesLikeName(it) } ||
            parentFolders.any {
                CategoryLogic.categoryOfSegment(it) != null
            }

        var (quality, qualityRank) = qualityOf(stem) ?: ("SD" to 0)
        if (qualityRank == 0 && folderFacts != null) {
            // "Title (TV Series 2020–) 720p" folder, plain episode file.
            qualityOf(folderFacts.qualitySuffix)?.let { (q, rank) ->
                quality = q
                qualityRank = rank
            }
        }

        var season: Int? = null
        var episode: Int? = null
        var episodeTitle: String? = null
        var showTitleOverride: String? = null
        var leadingYear: Int? = null
        var leadingYearTitle: String? = null
        var markerStart: Int? = null
        val fullMatch = episodeRegex.find(stem)
            ?: episodeAltRegex.find(stem)
        if (fullMatch != null) {
            season = fullMatch.groupValues[1].toIntOrNull()
            episode = fullMatch.groupValues[2].toIntOrNull()
            markerStart = fullMatch.range.first
        } else {
            // Episode-only names: "Episode 3", "Ep03", "E03", or a
            // bare number inside a Season folder.
            val wordMatch = episodeWordRegex.find(stem)
            val onlyMatch = if (inSeriesTree) {
                episodeOnlyRegex.find(stem)
            } else {
                null
            }
            // Bare number ("03.mkv") is an episode only inside a
            // proven series tree; "300.mkv" under Movies is a
            // movie. Four-digit years never match (1-3 digits).
            val bareMatch = if (inSeriesTree) {
                bareNumberRegex.find(stem.trim())
            } else {
                null
            }
            val match = wordMatch ?: onlyMatch ?: bareMatch
            if (match != null && inSeriesTree) {
                episode = match.groupValues[1].toIntOrNull()
                // "Season 2 Episode 3" in the file name itself.
                val seasonInName = seasonWordRegex.find(stem)
                    ?.groupValues?.get(1)?.toIntOrNull()
                season = seasonFromFolder ?: seasonInName ?: 1
                markerStart = match.range.first
                seasonWordRegex.find(stem)?.let {
                    if (it.range.first < (markerStart ?: Int.MAX_VALUE)) {
                        markerStart = it.range.first
                    }
                }
            }
        }
        if (episode == null) {
            // "Title EP09" / "Title #09": strong anywhere.
            epStrongRegex.find(stem)?.let { match ->
                val ep = match.groupValues[1].toIntOrNull()
                val before = stem.substring(0, match.range.first)
                val isYear = match.groupValues[1].length == 4 &&
                    ep != null && ep in 1900..2099
                if (ep != null && ep in 1..2000 && !isYear &&
                    cleanTitle(before).any { it.isLetter() }
                ) {
                    episode = ep
                    season = seasonFromFolder ?: 1
                    markerStart = match.range.first
                }
            }
        }
        if (episode == null) {
            // Leading episode number (v0.5.9): the file is
            // "40 - My Fair Lady Zorro" / "098 - Child
            // Psychology" inside the show's folder, so the
            // show name comes from the folder and the text
            // after the number is the episode's own name.
            // Accepted only with proof: a series/category
            // shelf above a real show folder, or sibling
            // evidence (forced). The separator is required
            // and a year-like 4-digit lead ("1917 - ...")
            // is NEVER an episode (filmography files are
            // "1928 - Champagne": year + title), so numbered movies
            // ("300", "12 Angry Men", "2001 A Space
            // Odyssey") stay movies.
            val lead = leadingEpisodeRegex.find(stem.trim())
            if (lead != null) {
                val digits = lead.groupValues[1]
                val ep = digits.toIntOrNull()
                val rest = lead.groupValues[2]
                val isYear = digits.length == 4 &&
                    ep != null && ep in 1900..2099
                val show = folderFacts?.title?.let { it to 1 }
                    ?: titleFolderIndexed(parentFolders)
                val shelfProof = inSeriesTree &&
                    show != null && show.second >= 1
                if (isYear && ep != null &&
                    cleanTitle(rest).any { it.isLetter() }
                ) {
                    // "1928 - Champagne": year + title, a
                    // movie (FolderGrouping may still keep a
                    // year-led collection together as a
                    // playlist, labelled by year, never by
                    // episode = year).
                    leadingYear = ep
                    leadingYearTitle = cleanTitle(
                        rest.replace(Regex("""\[[^\]]*\]"""), " ")
                            .replace(trailingNoiseRegex, "")
                            .replace(yearRegex, " ")
                    ).takeIf { it.isNotBlank() }
                }
                if (ep != null && ep in 1..2000 && !isYear &&
                    cleanTitle(rest).any { it.isLetter() } &&
                    show != null &&
                    ((forceTrailingEpisode &&
                        (show.second >= 1 ||
                            parentFolders.size == 1)) ||
                        shelfProof)
                ) {
                    episode = ep
                    season = seasonFromFolder ?: 1
                    showTitleOverride = show.first
                    episodeTitle = cleanTitle(
                        rest
                            .replace(Regex("""\[[^\]]*\]"""), " ")
                            .replace(trailingNoiseRegex, "")
                    ).takeIf { it.isNotBlank() }
                    markerStart = 0
                }
            }
        }
        if (episode == null) {
            // Trailing fansub numbering: "Title - 09",
            // "Title - 01 - Episode Name", "Title - 105",
            // "Title - 09v2 [720p]". The show title may itself
            // contain dashes; the LAST " - NN" is the episode.
            // Accepted only with proof: fansub prefix, a series
            // / category shelf, or sibling evidence (forced by
            // the caller after grouping). A lone "Title - 4"
            // under Movies stays a movie, and a trailing year
            // ("Title - 2024") is never an episode.
            val trimmed = stem
                .replace(Regex("""\[[^\]]*\]"""), " ")
                .trim()
                .replace(Regex("""(?:\s*\([^)]*\))+$"""), "")
                .replace(trailingNoiseRegex, "")
                .trim()
            trailingEpisodeRegex.find(trimmed)?.let { match ->
                val digits = match.groupValues[2]
                val ep = digits.toIntOrNull()
                val titlePart = match.groupValues[1]
                val isYear = digits.length == 4 &&
                    ep != null && ep in 1900..2099
                if (ep != null && ep in 1..2000 && !isYear &&
                    cleanTitle(titlePart).any { it.isLetter() } &&
                    (fansub || inSeriesTree ||
                        forceTrailingEpisode)
                ) {
                    episode = ep
                    season = seasonFromFolder ?: 1
                    episodeTitle = match.groupValues
                        .getOrNull(3)
                        ?.let { cleanTitle(it) }
                        ?.takeIf { it.isNotBlank() }
                    // Title is everything before the episode
                    // dash in the trimmed stem; markerStart is
                    // only used to cut the title, and the title
                    // part is a prefix of the trimmed stem.
                    markerStart = titlePart.length
                    // Rebuild stem so the title cut below uses
                    // the same text the match came from.
                    stem = trimmed
                }
            }
        }
        if (season == null && episode != null) season = seasonFromFolder ?: 1

        // The title is everything before the first marker (episode,
        // year or quality).
        var cut = stem.length
        markerStart?.let { cut = minOf(cut, it) }
        yearRegex.find(stem)?.let { cut = minOf(cut, it.range.first) }
        for ((regex, _) in qualityPatterns) {
            regex.find(stem)?.let { cut = minOf(cut, it.range.first) }
        }
        var title = showTitleOverride
            ?: leadingYearTitle
            ?: cleanTitle(stem.substring(0, cut))
        // Generic or empty filename titles take the series folder's
        // title, so dedupe keys match the same show on other servers.
        val generic = title.isBlank() ||
            normalize(title) in setOf("episode", "ep", "season") ||
            bareNumberRegex.matches(title)
        if (generic) {
            title = folderFacts?.title
                ?: titleFolderOf(parentFolders)
                ?: title
        }
        if (title.isBlank()) title = stem.replace('.', ' ').trim()
        val displayTitle = title.split(' ').joinToString(" ") { word ->
            if (word.length <= 2 && word.all { it.isUpperCase() }) word
            else word.replaceFirstChar { it.uppercase() }
        }

        // A series folder range is the release span; a year in the
        // episode filename alone is only a fallback start year.
        val year = folderFacts?.year
            ?: leadingYear
            ?: if (showTitleOverride != null) {
                // A year inside an episode name is not the
                // series' release year.
                null
            } else {
                yearRegex.find(stem)?.groupValues?.get(1)
                    ?.toIntOrNull()
            }
        val yearEnd = folderFacts?.yearEnd
        val yearOngoing = folderFacts?.yearOngoing ?: false
        val norm = normalize(title)

        return if (season != null && episode != null) {
            ParsedName(
                title = displayTitle,
                year = year,
                yearEnd = yearEnd,
                yearOngoing = yearOngoing,
                quality = quality,
                qualityRank = qualityRank,
                type = MediaType.EPISODE,
                season = season,
                episode = episode,
                mediaKey = "series|$norm|s${season}e${episode}",
                seriesKey = "series|$norm",
                episodeTitle = episodeTitle
            )
        } else {
            ParsedName(
                title = displayTitle,
                year = year,
                yearEnd = yearEnd,
                yearOngoing = yearOngoing,
                quality = quality,
                qualityRank = qualityRank,
                type = MediaType.MOVIE,
                season = null,
                episode = null,
                mediaKey = "movie|$norm|${year ?: 0}",
                seriesKey = null
            )
        }
    }
}

/** Minimal source facts needed to order playback/download attempts. */
data class SourceCandidate(
    val sourceId: Long,
    val serverId: Long,
    val qualityRank: Int,
    val sizeBytes: Long,
    val serverSuccess: Int,
    val serverFailure: Int
)

object SourceOrdering {

    /** Higher is better. Reliability breaks quality ties. */
    fun score(candidate: SourceCandidate): Double {
        val total = candidate.serverSuccess + candidate.serverFailure
        val reliability = if (total == 0) 0.5
            else candidate.serverSuccess.toDouble() / total.toDouble()
        return candidate.qualityRank * 100.0 + reliability * 10.0 +
            minOf(candidate.sizeBytes / 1_000_000_000.0, 5.0)
    }

    /** Best-first order for the Play button and the source list. */
    fun bestFirst(candidates: List<SourceCandidate>): List<SourceCandidate> =
        candidates.sortedByDescending { score(it) }

    /**
     * Source order for the Default quality setting. AUTO is the
     * balanced best-first score; HIGHEST/LOWEST pin the quality
     * rank first and use the score only inside one rank.
     */
    fun ordered(
        candidates: List<SourceCandidate>,
        mode: QualityMode
    ): List<SourceCandidate> = when (mode) {
        QualityMode.AUTO -> bestFirst(candidates)
        QualityMode.HIGHEST -> candidates.sortedWith(
            compareByDescending<SourceCandidate> { it.qualityRank }
                .thenByDescending { score(it) }
        )
        QualityMode.LOWEST -> candidates.sortedWith(
            compareBy<SourceCandidate> { it.qualityRank }
                .thenByDescending { score(it) }
        )
    }

    /**
     * Fallback order after [failed] broke: same quality first (so the
     * picture does not change), then the rest best-first. Already
     * tried sources are never repeated.
     */
    fun fallbackOrder(
        candidates: List<SourceCandidate>,
        failed: SourceCandidate,
        triedSourceIds: Set<Long>
    ): List<SourceCandidate> {
        val remaining = candidates.filter { it.sourceId !in triedSourceIds }
        val sameQuality = remaining.filter { it.qualityRank == failed.qualityRank }
        val others = remaining.filter { it.qualityRank != failed.qualityRank }
        return bestFirst(sameQuality) + bestFirst(others)
    }

    /**
     * Best lower-quality source for a slow connection, or
     * null when nothing lower exists. With a measured speed
     * it picks the highest quality below [current] whose
     * estimated bitrate fits that speed (so a very slow
     * connection can drop 1080p straight to 480p instead of
     * stalling again at 720p); if nothing fits, the lowest
     * quality. Without a speed it steps one quality down.
     * Untried sources win inside the chosen quality, then
     * the usual reliability score. Rank only ever decreases,
     * so repeated auto-switches cannot loop.
     */
    fun lowerQuality(
        candidates: List<SourceCandidate>,
        current: SourceCandidate,
        triedSourceIds: Set<Long>,
        networkBps: Long = 0,
        durationMs: Long = 0
    ): SourceCandidate? {
        val lower = candidates.filter {
            it.qualityRank < current.qualityRank
        }
        if (lower.isEmpty()) return null
        val pool = if (networkBps > 0) {
            val fitting = lower.filter {
                AdaptiveBufferLogic.requiredBitrateBps(
                    formatBitrateBps = 0,
                    sizeBytes = it.sizeBytes,
                    durationMs = durationMs,
                    qualityRank = it.qualityRank
                ) <= networkBps * 11 / 10
            }
            if (fitting.isNotEmpty()) {
                val bestRank = fitting.maxOf { it.qualityRank }
                fitting.filter { it.qualityRank == bestRank }
            } else {
                val lowestRank = lower.minOf { it.qualityRank }
                lower.filter { it.qualityRank == lowestRank }
            }
        } else {
            val bestRank = lower.maxOf { it.qualityRank }
            lower.filter { it.qualityRank == bestRank }
        }
        return pool.sortedWith(
            compareBy<SourceCandidate> {
                it.sourceId in triedSourceIds
            }.thenByDescending { score(it) }
        ).firstOrNull()
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "Unknown size"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) "$bytes B"
    else String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) String.format("%d:%02d:%02d", hours, minutes, seconds)
    else String.format("%d:%02d", minutes, seconds)
}
