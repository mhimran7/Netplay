package com.wistream.app.data

/**
 * Pure library grouping / filtering / sorting. No Android
 * dependencies, so Home, Search and the series detail all derive
 * their counts from the same data and can never disagree.
 */

enum class LibraryFilter { ALL, MOVIES, SERIES }

enum class LibrarySort { RECENT, AZ, ZA, YEAR, YEAR_OLD }

enum class WatchedFilter { ANY, WATCHED, UNWATCHED }

/**
 * Category inferred from the server folder path (v0.4.0 design
 * chips). NONE = plain movie/series. Detection is honest: only
 * folder names prove a category, titles never do.
 */
enum class MediaCategory(val label: String) {
    NONE(""), ANIME("Anime"), KDRAMA("K-Drama"), CARTOON("Cartoon")
}

object CategoryLogic {

    private fun normalized(segment: String): String =
        CrawlNames.decodeSegment(segment).lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun words(segment: String): List<String> =
        normalized(segment).split(' ').filter { it.isNotBlank() }

    // Words that may follow a category phrase inside a category
    // folder name ("Cartoon Movies 2024", "Anime Series Hindi
    // Dubbed"). Anything else ("Anime Girl", "Cartoon Network
    // Shows" is fine, "Kids In Love" is not a phrase at all)
    // means the segment is a title, not a category.
    private val remainderWords = setOf(
        "movie", "movies", "series", "tv", "show", "shows",
        "collection", "hd", "uhd", "4k", "720p", "1080p", "480p",
        "english", "bangla", "bengali", "hindi", "urdu", "tamil",
        "telugu", "dubbed", "subbed", "subtitle", "subtitles",
        "dual", "audio", "web", "season", "seasons", "part",
        "vol", "volume", "network", "kids", "children", "family",
        "all", "new", "latest", "old", "classic", "classics",
        "full", "complete", "anime", "cartoon", "cartoons",
        "animation", "animated", "drama", "korean"
    )

    // Language/audience words that may precede the phrase
    // ("Bangla Cartoon", "Hindi Dubbed Anime", "Kids Cartoon").
    private val leadingModifiers = setOf(
        "bangla", "bengali", "hindi", "english", "urdu", "tamil",
        "telugu", "dubbed", "subbed", "dual", "audio", "kids",
        "children"
    )

    // Category phrases, longest first per category. "kids" alone
    // is deliberately absent: Kids / Kids Movies is a family
    // shelf, not proof of cartoon ("Kids Cartoon" still counts
    // through the cartoon phrase). "korean" alone is absent too:
    // Korean Movies is not K-Drama.
    private val phrases: List<Pair<List<String>, MediaCategory>> =
        listOf(
            listOf("k", "drama") to MediaCategory.KDRAMA,
            listOf("kdrama") to MediaCategory.KDRAMA,
            listOf("korean", "drama") to MediaCategory.KDRAMA,
            listOf("korean", "series") to MediaCategory.KDRAMA,
            listOf("korean", "tv") to MediaCategory.KDRAMA,
            listOf("korean", "web", "series") to MediaCategory.KDRAMA,
            listOf("anime") to MediaCategory.ANIME,
            listOf("cartoon") to MediaCategory.CARTOON,
            listOf("cartoons") to MediaCategory.CARTOON,
            listOf("animation") to MediaCategory.CARTOON,
            listOf("animated") to MediaCategory.CARTOON
        )

    /**
     * Category of ONE folder segment, or null when the segment is
     * not a category folder. The segment must start with a
     * category phrase (after optional language modifiers) and
     * contain only category-ish words after it, so a category
     * word buried in a title ("Kids In Love", "The Anime Girl",
     * "Animation Studio") never counts.
     */
    fun categoryOfSegment(segment: String): MediaCategory? {
        var rest = words(segment)
        while (rest.size > 1 && rest.first() in leadingModifiers) {
            rest = rest.drop(1)
        }
        if (rest.isEmpty()) return null
        for ((phrase, category) in phrases) {
            if (rest.size < phrase.size) continue
            if (rest.subList(0, phrase.size) != phrase) continue
            val remainder = rest.drop(phrase.size)
            if (remainder.all {
                    it in remainderWords ||
                        it.all { c -> c.isDigit() }
                }
            ) {
                return category
            }
        }
        return null
    }

    private val yearWord = Regex("^(19|20)\\d{2}$")
    private val qualityWords = setOf(
        "720p", "1080p", "480p", "360p", "1440p", "2160p", "4k",
        "uhd", "bluray", "webrip", "webdl", "hdtv", "dvdrip"
    )

    /** Folder that names one title: carries a year, a quality or
     *  a TV Series marker ("Kids In Love (2016)"). */
    private fun isTitleLike(segment: String): Boolean {
        val w = words(segment)
        if (w.any { yearWord.matches(it) }) return true
        if (w.any { it in qualityWords }) return true
        val n = normalized(segment)
        return n.contains("tv series") ||
            n.contains("tv mini series")
    }

    /** Generic shelf above a title folder ("Movies", "English",
     *  "TV Series", "A - F", "2024", "720p"). When the deepest
     *  folder sits under one of these, it is the title folder. */
    private fun isGenericShelf(segment: String): Boolean {
        val w = words(segment)
        if (w.isEmpty()) return true
        if (w.size == 1) {
            val only = w.first()
            if (only.length == 1) return true // letter folder "K"
            if (yearWord.matches(only)) return true
            if (only in qualityWords) return true
            if (only.all { it.isDigit() }) return true
        }
        // Letter range "A F" / "M R" / "0 9".
        if (w.size == 2 && w.all { it.length == 1 }) return true
        val n = normalized(segment)
        if (n in setOf(
                "movies", "movie", "english", "hindi", "bangla",
                "bengali", "urdu", "tamil", "telugu", "tv series",
                "web series", "series", "tv shows", "tv show",
                "drama series", "english movies", "hindi movies",
                "bangla movies", "english series", "hindi series",
                "bangla series", "dual audio", "latest", "new"
            )
        ) {
            return true
        }
        return n.endsWith(" movies") || n.endsWith(" series") ||
            n.endsWith(" tv series") || n.endsWith(" web series")
    }

    /**
     * Category from a file path. Only true category folder
     * segments above the title folder count; the title folder,
     * season folders, letter ranges and quality/year folders
     * never classify. The deepest (nearest) category segment
     * wins: "Animation/Anime" is Anime, "Anime/Cartoon" is
     * Cartoon. Folder names are the only signal — a server that
     * files a cartoon under Movies cannot be detected.
     */
    fun detect(path: String): MediaCategory {
        var segments = path.split('/').filter { it.isNotBlank() }
        if (segments.isNotEmpty()) {
            val last = segments.last()
            val ext = last.substringAfterLast('.', "")
                .lowercase()
            if (ext in FilenameParser.videoExtensions ||
                ext in FilenameParser.subtitleExtensions
            ) {
                segments = segments.dropLast(1)
            }
        }
        // Season folders hold episodes, never a category.
        val folders = segments.filter {
            !CrawlNames.isSeasonFolder(
                CrawlNames.decodeSegment(it)
            )
        }
        if (folders.isEmpty()) return MediaCategory.NONE

        // The deepest folder is the title folder when it looks
        // like one, when a category shelf sits above it, or when
        // it sits under a generic shelf. Only a file directly
        // inside a category folder lets that folder classify.
        val deepest = folders.last()
        val above = folders.dropLast(1)
        val deepestIsTitle = isTitleLike(deepest) ||
            above.any { categoryOfSegment(it) != null } ||
            (above.isNotEmpty() && isGenericShelf(above.last()))
        val candidates = if (deepestIsTitle) above else folders

        for (segment in candidates.asReversed()) {
            categoryOfSegment(segment)?.let { return it }
        }
        return MediaCategory.NONE
    }

    /**
     * Title-level category from several source paths (same title
     * on several servers): the most-voted real category wins, so
     * one server's plain "Movies" shelf does not erase another
     * server's "Anime" shelf, and no category at all stays NONE.
     */
    fun detectFromPaths(paths: List<String>): MediaCategory {
        val votes = paths.map { detect(it) }
            .filter { it != MediaCategory.NONE }
            .groupingBy { it }.eachCount()
        if (votes.isEmpty()) return MediaCategory.NONE
        return votes.entries
            .sortedWith(
                compareByDescending<Map.Entry<MediaCategory, Int>> {
                    it.value
                }.thenBy { it.key.ordinal }
            )
            .first().key
    }

    fun fromStored(value: String?): MediaCategory =
        runCatching { MediaCategory.valueOf(value ?: "") }
            .getOrDefault(MediaCategory.NONE)
}

/** Recent search queries, newest first, persisted as settings. */
object RecentSearches {
    const val MAX = 10

    fun add(current: List<String>, query: String): List<String> {
        val cleaned = query.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isBlank()) return current
        return (listOf(cleaned) + current.filter {
            !it.equals(cleaned, ignoreCase = true)
        }).take(MAX)
    }

    fun encode(list: List<String>): String =
        list.joinToString("\n")

    fun decode(raw: String): List<String> =
        raw.split('\n').map { it.trim() }
            .filter { it.isNotBlank() }.take(MAX)
}

/**
 * Advanced library filters (v0.2.4). Empty sets / null range mean
 * "any". A series matches a year when its year range intersects
 * the selected year(s) or range; titles with no known year are
 * excluded only while a year filter is active.
 */
data class LibraryFilters(
    val type: LibraryFilter = LibraryFilter.ALL,
    val years: Set<Int> = emptySet(),
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val qualities: Set<String> = emptySet(),
    val serverIds: Set<Long> = emptySet(),
    val favoritesOnly: Boolean = false,
    val watched: WatchedFilter = WatchedFilter.ANY,
    /** Anime/K-Drama/Cartoon chip; null = any category. */
    val category: MediaCategory? = null
) {
    val hasYearFilter: Boolean
        get() = years.isNotEmpty() || yearFrom != null || yearTo != null

    /** Number shown on the Filters button. */
    val activeCount: Int
        get() = (if (type != LibraryFilter.ALL) 1 else 0) +
            years.size +
            (if (yearFrom != null || yearTo != null) 1 else 0) +
            qualities.size + serverIds.size +
            (if (favoritesOnly) 1 else 0) +
            (if (watched != WatchedFilter.ANY) 1 else 0) +
            (if (category != null) 1 else 0)

    val isActive: Boolean get() = activeCount > 0
}

/** One deduplicated title: a movie, or a whole series. */
data class LibraryTitle(
    val key: String,
    val title: String,
    val year: Int?,
    val yearEnd: Int?,
    val yearOngoing: Boolean,
    val isSeries: Boolean,
    val seasonCount: Int,
    val episodeCount: Int,
    val sourceCount: Int,
    val qualitySummary: String,
    val addedAt: Long,
    /** Representative entry (the movie, or first episode). */
    val entry: MediaEntry,
    val seriesKey: String?,
    /** Every quality any source of this title has. */
    val qualities: Set<String> = emptySet(),
    /** serverId -> server name for every source of this title. */
    val servers: Map<Long, String> = emptyMap(),
    val favorite: Boolean = false,
    /** Movie watched, or every playable episode watched. */
    val watched: Boolean = false,
    val category: MediaCategory = MediaCategory.NONE
) {
    val yearLabel: String?
        get() = formatYearLabel(year, yearEnd, yearOngoing)

    /** "2018–2024 · Series · 6 seasons · 80 episodes · 720p" */
    val detailLine: String
        get() {
            val parts = mutableListOf<String>()
            yearLabel?.let { parts.add(it) }
            if (category != MediaCategory.NONE) {
                parts.add(category.label)
            }
            if (isSeries) {
                if (category == MediaCategory.NONE) parts.add("Series")
                parts.add(
                    if (seasonCount == 1) "1 season"
                    else "$seasonCount seasons"
                )
                parts.add(
                    if (episodeCount == 1) "1 episode"
                    else "$episodeCount episodes"
                )
            } else if (category == MediaCategory.NONE) {
                parts.add("Movie")
            }
            if (qualitySummary.isNotBlank()) parts.add(qualitySummary)
            return parts.joinToString(" · ")
        }
}

object LibraryLogic {

    /** What removing one server does to the library (v0.6.4). */
    data class ServerRemovalSummary(
        val leavingMovies: Int,
        val leavingSeries: Int,
        val leavingAnime: Int,
        val leavingKDrama: Int,
        val leavingCartoon: Int,
        val stayingTitles: Int
    ) {
        val leavingTitles: Int get() = leavingMovies + leavingSeries

        /** Warning body for the Remove-server dialog. */
        fun message(): String {
            val parts = mutableListOf<String>()
            if (leavingTitles == 0) {
                parts.add(
                    "No movies or series from this server are " +
                        "in the library."
                )
            } else {
                val counts = mutableListOf<String>()
                if (leavingMovies > 0) {
                    counts.add(
                        "$leavingMovies " +
                            if (leavingMovies == 1) "movie"
                            else "movies"
                    )
                }
                if (leavingSeries > 0) {
                    counts.add("$leavingSeries series")
                }
                var line = counts.joinToString(" and ") +
                    " from this server will be removed " +
                    "from the app."
                val cats = mutableListOf<String>()
                if (leavingAnime > 0) {
                    cats.add("$leavingAnime anime")
                }
                if (leavingKDrama > 0) {
                    cats.add("$leavingKDrama K-drama")
                }
                if (leavingCartoon > 0) {
                    cats.add("$leavingCartoon cartoon")
                }
                if (cats.isNotEmpty()) {
                    line += " That includes " +
                        cats.joinToString(", ") + "."
                }
                parts.add(line)
            }
            if (stayingTitles > 0) {
                parts.add(
                    "$stayingTitles " +
                        (if (stayingTitles == 1) "title is"
                        else "titles are") +
                        " also on another server and will stay."
                )
            }
            parts.add(
                "Downloaded files stay on the phone. Watch " +
                    "history and Watch later are kept — add " +
                    "this server again and rescan to bring " +
                    "the titles back."
            )
            return parts.joinToString(" ")
        }
    }

    /**
     * Titles whose every source is on [serverId] leave the
     * library when it is removed; titles with a source on
     * another server stay. Series count once per show.
     */
    fun serverRemovalSummary(
        library: List<MediaEntry>,
        serverId: Long
    ): ServerRemovalSummary {
        val leavingMovies = mutableSetOf<Long>()
        val leavingSeries = mutableSetOf<String>()
        val staying = mutableSetOf<String>()
        val anime = mutableSetOf<String>()
        val kdrama = mutableSetOf<String>()
        val cartoon = mutableSetOf<String>()
        for (entry in library) {
            if (entry.sources.none { it.serverId == serverId }) {
                continue
            }
            val titleKey = if (entry.type == MediaType.EPISODE) {
                "s:" + (entry.seriesKey ?: entry.title.lowercase())
            } else {
                "m:" + entry.id
            }
            if (entry.sources.any { it.serverId != serverId }) {
                staying.add(titleKey)
                continue
            }
            if (entry.type == MediaType.EPISODE) {
                leavingSeries.add(titleKey)
            } else {
                leavingMovies.add(entry.id)
            }
            when (entry.category) {
                MediaCategory.ANIME -> anime.add(titleKey)
                MediaCategory.KDRAMA -> kdrama.add(titleKey)
                MediaCategory.CARTOON -> cartoon.add(titleKey)
                MediaCategory.NONE -> Unit
            }
        }
        // A show with some episodes only here and some also
        // elsewhere stays as a title; do not count it leaving.
        val seriesLeaving = leavingSeries - staying
        return ServerRemovalSummary(
            leavingMovies = leavingMovies.size,
            leavingSeries = seriesLeaving.size,
            leavingAnime = (anime - staying).size,
            leavingKDrama = (kdrama - staying).size,
            leavingCartoon = (cartoon - staying).size,
            stayingTitles = staying.size
        )
    }

    private fun qualitySummaryOf(sources: List<Source>): String =
        sources.groupBy { it.quality }
            .entries
            .sortedByDescending { (_, list) ->
                list.maxOf { it.qualityRank }
            }
            .joinToString(" / ") { it.key }

    /**
     * Seasons that actually have playable episodes, ascending,
     * each with its episodes in episode order. Header counts and
     * season chips both come from this list.
     */
    fun seasonsOf(
        episodes: List<MediaEntry>
    ): List<Pair<Int, List<MediaEntry>>> =
        episodes
            .filter { it.sources.isNotEmpty() && it.season != null }
            .groupBy { it.season!! }
            .entries
            .sortedBy { it.key }
            .map { (season, list) ->
                season to list.sortedBy { it.episode ?: 0 }
            }

    /** All deduplicated titles in the library. */
    fun titles(library: List<MediaEntry>): List<LibraryTitle> {
        val result = mutableListOf<LibraryTitle>()
        val episodesBySeries = library
            .filter { it.type == MediaType.EPISODE }
            .groupBy { it.seriesKey ?: it.mediaKey }
        for ((key, episodes) in episodesBySeries) {
            val playable = episodes.filter { it.sources.isNotEmpty() }
            if (playable.isEmpty()) continue
            val seasons = seasonsOf(playable)
            val sources = playable.flatMap { it.sources }
            result.add(
                LibraryTitle(
                    key = key,
                    title = playable.first().title,
                    year = playable.mapNotNull { it.year }.minOrNull(),
                    yearEnd = playable.mapNotNull { it.yearEnd }
                        .maxOrNull(),
                    yearOngoing = playable.any { it.yearOngoing },
                    isSeries = true,
                    seasonCount = seasons.size,
                    episodeCount = seasons.sumOf { it.second.size },
                    sourceCount = sources.size,
                    qualitySummary = qualitySummaryOf(sources),
                    addedAt = playable.maxOf { it.addedAt },
                    entry = playable.first(),
                    seriesKey = playable.first().seriesKey,
                    qualities = sources.map { it.quality }.toSet(),
                    servers = sources.associate {
                        it.serverId to it.serverName
                    },
                    favorite = playable.any { it.favorite },
                    watched = playable.all { it.watched },
                    category = playable.firstOrNull {
                        it.category != MediaCategory.NONE
                    }?.category ?: MediaCategory.NONE
                )
            )
        }
        for (movie in library.filter {
            it.type == MediaType.MOVIE && it.sources.isNotEmpty()
        }) {
            result.add(
                LibraryTitle(
                    key = movie.mediaKey,
                    title = movie.title,
                    year = movie.year,
                    yearEnd = movie.yearEnd,
                    yearOngoing = movie.yearOngoing,
                    isSeries = false,
                    seasonCount = 0,
                    episodeCount = 0,
                    sourceCount = movie.sources.size,
                    qualitySummary = qualitySummaryOf(movie.sources),
                    addedAt = movie.addedAt,
                    entry = movie,
                    seriesKey = null,
                    qualities = movie.sources.map { it.quality }.toSet(),
                    servers = movie.sources.associate {
                        it.serverId to it.serverName
                    },
                    favorite = movie.favorite,
                    watched = movie.watched,
                    category = movie.category
                )
            )
        }
        return result
    }

    /** (movies, series) deduplicated title totals. */
    fun totals(library: List<MediaEntry>): Pair<Int, Int> {
        val all = titles(library)
        return all.count { !it.isSeries } to all.count { it.isSeries }
    }

    /** Inclusive year span a title covers; null when unknown. */
    fun yearSpan(title: LibraryTitle): IntRange? {
        val start = title.year ?: return null
        val end = when {
            title.yearEnd != null -> maxOf(start, title.yearEnd)
            title.yearOngoing -> Int.MAX_VALUE
            else -> start
        }
        return start..end
    }

    private fun matchesYear(
        title: LibraryTitle,
        filters: LibraryFilters
    ): Boolean {
        if (!filters.hasYearFilter) return true
        val span = yearSpan(title) ?: return false
        if (filters.years.isNotEmpty() &&
            filters.years.none { it in span }
        ) {
            return false
        }
        val from = filters.yearFrom ?: Int.MIN_VALUE
        val to = filters.yearTo ?: Int.MAX_VALUE
        return span.first <= to && span.last >= from
    }

    fun matches(
        title: LibraryTitle,
        filters: LibraryFilters,
        query: String = ""
    ): Boolean {
        val typeOk = when (filters.type) {
            LibraryFilter.ALL -> true
            LibraryFilter.MOVIES -> !title.isSeries
            LibraryFilter.SERIES -> title.isSeries
        }
        if (!typeOk) return false
        if (filters.category != null &&
            title.category != filters.category
        ) {
            return false
        }
        if (filters.favoritesOnly && !title.favorite) return false
        when (filters.watched) {
            WatchedFilter.ANY -> Unit
            WatchedFilter.WATCHED -> if (!title.watched) return false
            WatchedFilter.UNWATCHED -> if (title.watched) return false
        }
        if (!matchesYear(title, filters)) return false
        if (filters.qualities.isNotEmpty() &&
            title.qualities.intersect(filters.qualities).isEmpty()
        ) {
            return false
        }
        if (filters.serverIds.isNotEmpty() &&
            title.servers.keys.intersect(filters.serverIds).isEmpty()
        ) {
            return false
        }
        if (query.isBlank()) return true
        // Advanced fuzzy search (v0.4.1): partial words, any
        // word order, joined words and typos all match; a year
        // typed in the query boosts that year.
        val parsed = SearchEngine.parseQuery(query)
        if (parsed.isEmpty) return true
        return SearchEngine.score(
            parsed,
            SearchEngine.prepareCached(title.title),
            title.year,
            title.yearEnd
        ) != null
    }

    /**
     * Filter + search + sort in one place so Home and Search behave
     * identically. Year sorts put unknown years last both ways.
     */
    fun apply(
        titles: List<LibraryTitle>,
        filters: LibraryFilters,
        sort: LibrarySort,
        query: String = ""
    ): List<LibraryTitle> {
        // With a query, fuzzy matches are relevance-ranked
        // (exact above typo) unless the user picked an explicit
        // alphabetical/year sort; filters apply either way.
        if (query.isNotBlank()) {
            val pool = titles.filter { matches(it, filters, "") }
            val ranked = SearchEngine.rank(
                pool, query,
                titleOf = { it.title },
                yearOf = { it.year },
                yearEndOf = { it.yearEnd },
                addedAtOf = { it.addedAt }
            ).map { it.item }
            if (sort == LibrarySort.RECENT) return ranked
            return sortTitles(ranked, sort)
        }
        val filtered = titles.filter { matches(it, filters, "") }
        return sortTitles(filtered, sort)
    }

    fun sortTitles(
        filtered: List<LibraryTitle>,
        sort: LibrarySort
    ): List<LibraryTitle> {
        return when (sort) {
            LibrarySort.RECENT ->
                filtered.sortedByDescending { it.addedAt }
            LibrarySort.AZ ->
                filtered.sortedBy { it.title.lowercase() }
            LibrarySort.ZA ->
                filtered.sortedByDescending { it.title.lowercase() }
            LibrarySort.YEAR -> filtered.sortedWith(
                compareByDescending<LibraryTitle> {
                    it.year ?: Int.MIN_VALUE
                }.thenBy { it.title.lowercase() }
            )
            LibrarySort.YEAR_OLD -> filtered.sortedWith(
                compareBy<LibraryTitle> { it.year ?: Int.MAX_VALUE }
                    .thenBy { it.title.lowercase() }
            )
        }
    }

    /**
     * Featured carousel (v0.6.6): the newest [limit] titles by
     * added time, honouring the same filters as the grid.
     * Stable tie-break (title, then key) so equal added times
     * never reshuffle between recompositions.
     */
    fun featured(
        titles: List<LibraryTitle>,
        filters: LibraryFilters,
        limit: Int = 10
    ): List<LibraryTitle> =
        titles.filter { matches(it, filters, "") }
            .sortedWith(
                compareByDescending<LibraryTitle> { it.addedAt }
                    .thenBy { it.title.lowercase() }
                    .thenBy { it.key }
            )
            .take(limit.coerceAtLeast(0))

    /** Backwards-compatible simple filter used by older callers. */
    fun apply(
        titles: List<LibraryTitle>,
        filter: LibraryFilter,
        sort: LibrarySort,
        query: String = ""
    ): List<LibraryTitle> =
        apply(titles, LibraryFilters(type = filter), sort, query)

    /**
     * Years present in the library, newest first, each with how
     * many titles selecting it would match (a series counts for
     * every year of its range, ongoing up to [currentYear]).
     */
    fun availableYears(
        titles: List<LibraryTitle>,
        currentYear: Int
    ): List<Pair<Int, Int>> {
        val counts = mutableMapOf<Int, Int>()
        for (title in titles) {
            val span = yearSpan(title) ?: continue
            val end = minOf(span.last, currentYear)
            if (end < span.first) continue
            // Cap pathological spans; real ranges are far shorter.
            val cappedEnd = minOf(end, span.first + 80)
            for (year in span.first..cappedEnd) {
                counts[year] = (counts[year] ?: 0) + 1
            }
        }
        return counts.entries
            .sortedByDescending { it.key }
            .map { it.key to it.value }
    }

    private val qualityOrder =
        listOf("4K", "1440p", "1080p", "720p", "480p", "SD")

    /** Qualities present, best first, with matching title counts. */
    fun availableQualities(
        titles: List<LibraryTitle>
    ): List<Pair<String, Int>> {
        val counts = mutableMapOf<String, Int>()
        for (title in titles) {
            for (quality in title.qualities) {
                counts[quality] = (counts[quality] ?: 0) + 1
            }
        }
        return counts.entries
            .sortedWith(
                compareBy<Map.Entry<String, Int>> { entry ->
                    val rank = qualityOrder.indexOf(entry.key)
                    if (rank < 0) qualityOrder.size else rank
                }.thenBy { it.key }
            )
            .map { it.key to it.value }
    }

    /** Servers present in the library: (id, name, title count). */
    fun availableServers(
        titles: List<LibraryTitle>
    ): List<Triple<Long, String, Int>> {
        val names = mutableMapOf<Long, String>()
        val counts = mutableMapOf<Long, Int>()
        for (title in titles) {
            for ((id, name) in title.servers) {
                names[id] = name
                counts[id] = (counts[id] ?: 0) + 1
            }
        }
        return counts.entries
            .map { (id, count) -> Triple(id, names[id] ?: "Server", count) }
            .sortedBy { it.second.lowercase() }
    }
}

/** Collection (Downloads) folder sections, per the v0.4.0 design. */
enum class CollectionSection(val label: String) {
    SERIES("Series"), MOVIES("Movies"), ANIME("Anime")
}

/** One folder in Collection: a series, a movie, or a stream file. */
data class CollectionGroup(
    val key: String,
    val title: String,
    val section: CollectionSection,
    val items: List<DownloadItem>,
    /** Representative library entry, when the download has one. */
    val entry: MediaEntry?,
    val seasonCount: Int,
    val episodeCount: Int
) {
    val totalBytes: Long
        get() = items.sumOf {
            maxOf(it.totalBytes, it.downloadedBytes)
        }

    /** "Season 1 · 3 episodes" / "2 seasons · 5 episodes" / "1 file". */
    val detailLine: String
        get() = when {
            episodeCount > 0 && seasonCount == 1 ->
                "Season 1 · $episodeCount episode" +
                    if (episodeCount == 1) "" else "s"
            episodeCount > 0 ->
                "$seasonCount seasons · $episodeCount episodes"
            items.size == 1 -> "1 file"
            else -> "${items.size} files"
        }
}

object CollectionLogic {

    /**
     * Group downloads into folders. Episodes of one series share a
     * folder; a movie is its own folder; Anime-category titles go
     * to the Anime section; network-stream downloads (no library
     * entry) are single-file folders under Movies. Item order is
     * season/episode for series, newest first otherwise.
     */
    fun group(
        downloads: List<DownloadItem>,
        library: List<MediaEntry>
    ): List<CollectionGroup> {
        val byId = library.associateBy { it.id }
        val grouped = linkedMapOf<String, MutableList<DownloadItem>>()
        val entries = mutableMapOf<String, MediaEntry?>()
        for (item in downloads) {
            val entry = byId[item.mediaId]
            val key = when {
                entry != null && entry.type == MediaType.EPISODE ->
                    "series:" + (entry.seriesKey ?: entry.mediaKey)
                entry != null -> "movie:" + entry.mediaKey
                item.streamId > 0 -> "stream:" + item.streamId
                else -> "download:" + item.id
            }
            grouped.getOrPut(key) { mutableListOf() }.add(item)
            if (key !in entries) entries[key] = entry
        }
        return grouped.map { (key, items) ->
            val entry = entries[key]
            val itemEntries = items.mapNotNull { byId[it.mediaId] }
            val isSeries = itemEntries.any {
                it.type == MediaType.EPISODE
            }
            val category = itemEntries.firstOrNull {
                it.category != MediaCategory.NONE
            }?.category ?: MediaCategory.NONE
            val section = when {
                category == MediaCategory.ANIME ->
                    CollectionSection.ANIME
                isSeries -> CollectionSection.SERIES
                else -> CollectionSection.MOVIES
            }
            val sortedItems = if (isSeries) {
                items.sortedWith(
                    compareBy<DownloadItem> {
                        byId[it.mediaId]?.season ?: 0
                    }.thenBy { byId[it.mediaId]?.episode ?: 0 }
                        .thenBy { it.createdAt }
                )
            } else {
                items.sortedByDescending { it.createdAt }
            }
            val seasons = itemEntries
                .filter { it.type == MediaType.EPISODE }
                .mapNotNull { it.season }.distinct()
            CollectionGroup(
                key = key,
                title = entry?.title
                    ?: items.first().title,
                section = section,
                items = sortedItems,
                entry = entry,
                seasonCount = seasons.size,
                episodeCount = itemEntries.count {
                    it.type == MediaType.EPISODE
                }
            )
        }.sortedWith(
            compareBy<CollectionGroup> { it.section.ordinal }
                .thenBy { it.title.lowercase() }
        )
    }

    /** Sections present, in design order, each with its folders. */
    fun sections(
        groups: List<CollectionGroup>
    ): List<Pair<CollectionSection, List<CollectionGroup>>> =
        CollectionSection.entries.mapNotNull { section ->
            val list = groups.filter { it.section == section }
            if (list.isEmpty()) null else section to list
        }

    /**
     * Search-downloads with the same fuzzy engine as library
     * search: folder title match keeps the whole folder, else
     * only matching files stay. Best matches first.
     */
    fun search(
        groups: List<CollectionGroup>,
        query: String
    ): List<CollectionGroup> {
        if (query.isBlank()) return groups
        val parsed = SearchEngine.parseQuery(query)
        if (parsed.isEmpty) return groups
        val scored = mutableListOf<Pair<Int, CollectionGroup>>()
        for (group in groups) {
            val folderScore = SearchEngine.score(
                parsed, SearchEngine.prepareCached(group.title)
            )
            if (folderScore != null) {
                scored.add(folderScore to group)
                continue
            }
            var bestItemScore: Int? = null
            val matching = group.items.filter { item ->
                val s = SearchEngine.score(
                    parsed,
                    SearchEngine.prepareCached(
                        item.title + " " + item.fileName
                    )
                )
                if (s != null &&
                    (bestItemScore == null || s > bestItemScore!!)
                ) {
                    bestItemScore = s
                }
                s != null
            }
            if (matching.isNotEmpty()) {
                scored.add(
                    (bestItemScore ?: 0) to
                        group.copy(items = matching)
                )
            }
        }
        return scored
            .sortedByDescending { it.first }
            .map { it.second }
    }

    /** "S01 E01" for an episode download, else the file title. */
    fun itemLabel(item: DownloadItem, entry: MediaEntry?): String =
        if (entry != null && entry.type == MediaType.EPISODE &&
            entry.season != null && entry.episode != null
        ) {
            "S" + entry.season.toString().padStart(2, '0') +
                " E" + entry.episode.toString().padStart(2, '0')
        } else {
            item.title
        }

    /**
     * Watched label for a downloaded file: "watched", "48%
     * watched", or "new" — from real history only.
     */
    fun watchedLabel(
        entry: MediaEntry?,
        history: HistoryEntry?
    ): String = when {
        entry?.watched == true -> "watched"
        history != null && history.durationMs > 0 &&
            history.positionMs > 10_000 -> {
            val percent = (history.progress * 100).toInt()
            if (percent >= 95) "watched" else "$percent% watched"
        }
        else -> "new"
    }
}
