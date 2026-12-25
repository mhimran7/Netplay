package com.wistream.app.data

import java.text.Normalizer

/**
 * Advanced fuzzy title search (v0.4.1). Pure Kotlin, no Android
 * dependencies, no external API.
 *
 * People type only the start or end word of a title ("hunter" for
 * "The Hunters"), swap word order, join words ("spiderman" for
 * "Spider-Man") and misspell ("avangers", "huntar"). This engine
 * normalizes both sides (case, diacritics, punctuation, articles,
 * plural stemming, release-tag noise), then scores every query
 * token against the title tokens: exact, prefix, substring,
 * subsequence and Damerau edit distance (typos and transposed
 * letters), with phonetic-ish folds (ph/f, ck/k, z/s, i/y, doubled
 * letters) as a second chance. Exact matches always rank above
 * fuzzy ones; weak matches below the threshold are dropped so
 * results never flood.
 *
 * Performance: prepared (normalized) titles are cached per title
 * string in a bounded LRU, so per-keystroke searches over tens of
 * thousands of titles only run cheap token scoring with early
 * exits, never re-normalize or touch the database. Callers run it
 * off the main thread (debounced) — see SearchScreen.
 */
object SearchEngine {

    /** Minimum per-token score for a token to count as matched. */
    private const val TOKEN_THRESHOLD = 50

    /** Minimum average token score for a title to be a result. */
    private const val TITLE_THRESHOLD = 55

    private val articles = setOf("the", "a", "an")

    /** Release-tag noise that is never part of a real title. */
    private val noise = setOf(
        "1080p", "720p", "480p", "2160p", "1440p", "360p", "4k",
        "bluray", "blu", "ray", "brrip", "bdrip", "webrip",
        "web", "dl", "webdl", "hdrip", "dvdrip", "hdtv", "xvid",
        "divx", "x264", "x265", "h264", "h265", "hevc", "avc",
        "remux", "hdr", "hdr10", "dolby", "vision", "atmos",
        "truehd", "dts", "aac", "ac3", "eac3", "mp3", "10bit",
        "proper", "repack", "internal", "limited", "subbed",
        "dubbed", "esub", "msub", "hc", "cam", "ts", "hdts",
        "mkv", "mp4", "avi", "mov", "webm", "m4v", "rm", "rmvb",
        "wmv", "asf", "flv", "vob", "ogv", "divx"
    )

    private val episodeTag =
        Regex("^(s\\d{1,2}e\\d{1,3}|\\d{1,2}x\\d{2,3})$")

    private val yearToken = Regex("^(19\\d{2}|20\\d{2})$")

    // ---------------------------------------------------------------
    // Normalization
    // ---------------------------------------------------------------

    /**
     * Lowercase, strip diacritics (é -> e), apostrophes removed
     * (don't -> dont), "&" -> "and", other punctuation -> space.
     */
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(
            text, Normalizer.Form.NFD
        )
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            when {
                ch.code in 0x300..0x36F -> Unit // combining marks
                ch == '\'' || ch == '’' || ch == '`' -> Unit
                ch == '&' -> sb.append(" and ")
                ch.isLetterOrDigit() -> sb.append(ch.lowercaseChar())
                else -> sb.append(' ')
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** Light plural stemming: hunters->hunter, movies->movy. */
    fun stem(token: String): String {
        var t = token
        if (t.length > 4) {
            t = when {
                t.endsWith("sses") || t.endsWith("shes") ||
                    t.endsWith("ches") || t.endsWith("xes") ->
                    t.dropLast(2)
                t.endsWith("ies") -> t.dropLast(3) + "ie"
                t.endsWith("s") && !t.endsWith("ss") &&
                    !t.endsWith("us") && !t.endsWith("is") ->
                    t.dropLast(1)
                else -> t
            }
        }
        // movie/story unify: trailing -ie and -y both become -y,
        // so movies/movie and stories/story stem identically.
        if (t.length > 3 && t.endsWith("ie")) {
            t = t.dropLast(2) + "y"
        }
        return t
    }

    /**
     * Phonetic-ish fold for spelling variants: ph->f, ck->k,
     * x->ks, z->s, y->i, doubled letters collapsed.
     */
    fun fold(token: String): String {
        var t = token
            .replace("ph", "f")
            .replace("ck", "k")
            .replace("x", "ks")
            .replace('z', 's')
            .replace('y', 'i')
        val sb = StringBuilder(t.length)
        var prev = ' '
        for (ch in t) {
            if (ch != prev) sb.append(ch)
            prev = ch
        }
        t = sb.toString()
        return t
    }

    /** Tokens for matching: articles and release noise dropped. */
    fun tokensOf(text: String): List<String> {
        val raw = normalize(text).split(' ')
            .filter { it.isNotBlank() }
        val kept = raw.filter {
            it !in articles && it !in noise &&
                !episodeTag.matches(it)
        }
        // A title that is only articles/noise keeps its raw tokens.
        return kept.ifEmpty { raw }
    }

    // ---------------------------------------------------------------
    // Prepared titles + bounded cache
    // ---------------------------------------------------------------

    class Prepared internal constructor(
        val tokens: List<String>,
        val stems: List<String>,
        val foldedStems: List<String>,
        /** Article-free normalized title, space joined. */
        val phrase: String,
        /** Full normalized title including articles. */
        val rawPhrase: String,
        /** Tokens joined with no spaces (spiderman matching). */
        val compact: String,
        val foldedCompact: String
    )

    private const val CACHE_MAX = 60_000

    private val cache =
        object : LinkedHashMap<String, Prepared>(
            1024, 0.75f, true
        ) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, Prepared>
            ): Boolean = size > CACHE_MAX
        }

    fun prepare(title: String): Prepared {
        val tokens = tokensOf(title)
        val stems = tokens.map { stem(it) }
        val compact = stems.joinToString("")
        return Prepared(
            tokens = tokens,
            stems = stems,
            foldedStems = stems.map { fold(it) },
            phrase = tokens.joinToString(" "),
            rawPhrase = normalize(title),
            compact = compact,
            foldedCompact = fold(compact)
        )
    }

    /** Cached prepare: normalized once per distinct title. */
    fun prepareCached(title: String): Prepared =
        synchronized(cache) {
            cache.getOrPut(title) { prepare(title) }
        }

    // ---------------------------------------------------------------
    // Query parsing
    // ---------------------------------------------------------------

    class ParsedQuery internal constructor(
        val tokens: List<String>,
        val stems: List<String>,
        val foldedStems: List<String>,
        val phrase: String,
        val rawPhrase: String,
        val compact: String,
        val foldedCompact: String,
        /** Year typed in the query, if any (boost, not a filter). */
        val year: Int?
    ) {
        val isEmpty: Boolean get() = tokens.isEmpty() && year == null
    }

    fun parseQuery(raw: String): ParsedQuery {
        var year: Int? = null
        val withoutYear = normalize(raw).split(' ')
            .filter { it.isNotBlank() }
            .filter { token ->
                if (year == null && yearToken.matches(token)) {
                    year = token.toInt()
                    false
                } else {
                    true
                }
            }
        val kept = withoutYear.filter {
            it !in articles && it !in noise &&
                !episodeTag.matches(it)
        }
        val tokens = kept.ifEmpty {
            // Query was only articles/noise/year: keep words so
            // "the" still behaves, year-only stays year-only.
            if (year != null) emptyList() else withoutYear
        }
        val stems = tokens.map { stem(it) }
        val compact = stems.joinToString("")
        return ParsedQuery(
            tokens = tokens,
            stems = stems,
            foldedStems = stems.map { fold(it) },
            phrase = tokens.joinToString(" "),
            rawPhrase = normalize(raw),
            compact = compact,
            foldedCompact = fold(compact),
            year = year
        )
    }

    // ---------------------------------------------------------------
    // Scoring
    // ---------------------------------------------------------------

    /**
     * Damerau-Levenshtein distance with early exit: returns a
     * value > [max] as soon as the distance provably exceeds it.
     */
    fun editDistance(a: String, b: String, max: Int): Int {
        if (a == b) return 0
        val la = a.length
        val lb = b.length
        if (kotlin.math.abs(la - lb) > max) return max + 1
        var prevPrev = IntArray(lb + 1) { it }
        var prev = IntArray(lb + 1) { it }
        var cur = IntArray(lb + 1)
        for (i in 1..la) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..lb) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var best = minOf(
                    prev[j] + 1,          // delete
                    cur[j - 1] + 1,       // insert
                    prev[j - 1] + cost    // substitute / match
                )
                // Transposition: "hunetr" vs "hunter".
                if (i > 1 && j > 1 &&
                    a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]
                ) {
                    best = minOf(best, prevPrev[j - 2] + 1)
                }
                cur[j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > max) return max + 1
            val tmp = prevPrev
            prevPrev = prev
            prev = cur
            cur = tmp
        }
        return prev[lb]
    }

    private fun allowedEdits(length: Int): Int = when {
        length >= 7 -> 2
        length >= 4 -> 1
        else -> 0
    }

    private fun isSubsequence(needle: String, haystack: String):
        Boolean {
        var i = 0
        for (ch in haystack) {
            if (i < needle.length && needle[i] == ch) i++
        }
        return i == needle.length
    }

    private fun commonPrefix(a: String, b: String): Int {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return i
    }

    /**
     * Score one query token against one title token (both already
     * stemmed; folded forms passed alongside). 0 = no match.
     */
    fun tokenScore(
        q: String,
        qFolded: String,
        t: String,
        tFolded: String
    ): Int {
        if (q == t) return 100
        if (qFolded == tFolded && q.length >= 3) return 92
        // Prefix: "hunt" -> "hunter"; needs 2+ chars typed.
        if (q.length >= 2 && t.startsWith(q)) {
            return 90 - minOf(10, t.length - q.length)
        }
        if (t.length >= 3 && q.startsWith(t)) {
            return 82 - minOf(8, q.length - t.length)
        }
        if (q.length >= 3 && t.contains(q)) return 74
        if (t.length >= 3 && q.contains(t)) return 70
        // Typo tolerance, scaled by word length. Two edits are
        // allowed from 6 chars so "huntrs" still finds "hunter"
        // (it scores lower than a one-edit typo).
        val maxLen = maxOf(q.length, t.length)
        val minLen = minOf(q.length, t.length)
        val allowed = when {
            minLen >= 6 -> 2
            minLen >= 4 -> 1
            else -> 0
        }
        if (allowed > 0) {
            val d = minOf(
                editDistance(q, t, allowed),
                editDistance(qFolded, tFolded, allowed)
            )
            if (d in 1..allowed) {
                return if (d == 1) {
                    if (maxLen >= 7) 80 else 76
                } else {
                    64
                }
            }
        }
        // Long shared start with a mangled ending.
        if (q.length >= 5 && commonPrefix(q, t) >= 4 &&
            editDistance(q, t, 3) <= 3
        ) {
            return 58
        }
        // Subsequence: "hntr" -> "hunter".
        if (q.length >= 3 && isSubsequence(q, t)) {
            return 54 + (10 * q.length / maxOf(1, t.length))
        }
        return 0
    }

    /**
     * Score a parsed query against a prepared title. Null = not a
     * result. Higher is better; exact title > phrase start > all
     * tokens exact > prefix > fuzzy.
     */
    fun score(
        query: ParsedQuery,
        title: Prepared,
        year: Int? = null,
        yearEnd: Int? = null
    ): Int? {
        if (query.isEmpty) return null
        var total: Int
        if (query.tokens.isEmpty()) {
            // Year-only query: matches that year exactly.
            val y = query.year ?: return null
            val span = yearSpan(year, yearEnd) ?: return null
            return if (y in span) 90 else null
        }

        // Best distinct title token per query token (greedy).
        val used = BooleanArray(title.stems.size)
        var sum = 0
        var allExact = true
        for (qi in query.stems.indices) {
            var best = 0
            var bestIdx = -1
            for (ti in title.stems.indices) {
                if (used[ti]) continue
                val s = tokenScore(
                    query.stems[qi], query.foldedStems[qi],
                    title.stems[ti], title.foldedStems[ti]
                )
                if (s > best) {
                    best = s
                    bestIdx = ti
                    if (best == 100) break
                }
            }
            // A repeated query word may reuse a title token.
            if (best < TOKEN_THRESHOLD) {
                for (ti in title.stems.indices) {
                    val s = tokenScore(
                        query.stems[qi], query.foldedStems[qi],
                        title.stems[ti], title.foldedStems[ti]
                    )
                    if (s > best) best = s
                }
            }
            if (best < TOKEN_THRESHOLD) {
                // Joined-words fallback: "spiderman" against the
                // whole compact title, "johnwick" likewise.
                val compactScore = compactScore(query, title)
                return if (compactScore != null) {
                    withYearBoost(compactScore, query, year, yearEnd)
                } else {
                    null
                }
            }
            if (bestIdx >= 0) used[bestIdx] = true
            if (best < 100) allExact = false
            sum += best
        }
        val average = sum / query.stems.size
        if (average < TITLE_THRESHOLD) return null
        total = average

        // Phrase bonuses keep exact/ordered matches on top.
        total += when {
            title.phrase == query.phrase -> 60
            title.phrase.startsWith(query.phrase) -> 35
            query.phrase.length >= 3 &&
                title.phrase.contains(query.phrase) -> 25
            allExact -> 20
            else -> 0
        }
        // Typed article matches too: "the hunters" prefers the
        // title that really starts with "The".
        if (query.rawPhrase == title.rawPhrase) total += 10
        // Same token order as typed.
        if (query.stems.size > 1 && allExact) {
            val positions = query.stems.map { title.stems.indexOf(it) }
            if (positions.zipWithNext().all { it.first < it.second }) {
                total += 8
            }
        }
        // Shorter titles win for a single typed word:
        // "Hunter" above "Hunter Games".
        if (query.stems.size == 1) {
            total -= minOf(12, (title.stems.size - 1) * 3)
        }
        // Joined spelling can still beat token matching, but
        // only when words were actually joined/split — a plural
        // stem must not outrank the exact title.
        if (query.tokens.size != title.tokens.size) {
            compactScore(query, title)?.let {
                if (it > total) total = it
            }
        }
        return withYearBoost(total, query, year, yearEnd)
    }

    /** "spiderman" vs "Spider-Man", "johnwick" vs "John Wick". */
    private fun compactScore(
        query: ParsedQuery,
        title: Prepared
    ): Int? {
        val q = query.compact
        val t = title.compact
        if (q.length < 3 || t.isEmpty()) return null
        return when {
            q == t -> 160
            query.foldedCompact == title.foldedCompact -> 150
            t.startsWith(q) -> 128 - minOf(10, t.length - q.length)
            q.startsWith(t) && t.length >= 4 ->
                118 - minOf(8, q.length - t.length)
            t.contains(q) -> 112
            else -> {
                val allowed = allowedEdits(maxOf(q.length, t.length))
                    .let { if (q.length >= 8) maxOf(it, 2) else it }
                if (allowed == 0) {
                    null
                } else {
                    val d = minOf(
                        editDistance(q, t, allowed),
                        editDistance(
                            query.foldedCompact,
                            title.foldedCompact,
                            allowed
                        )
                    )
                    if (d in 1..allowed) 104 - d * 8 else null
                }
            }
        }
    }

    private fun yearSpan(year: Int?, yearEnd: Int?): IntRange? {
        val start = year ?: return null
        return start..maxOf(start, yearEnd ?: start)
    }

    private fun withYearBoost(
        score: Int,
        query: ParsedQuery,
        year: Int?,
        yearEnd: Int?
    ): Int {
        val y = query.year ?: return score
        val span = yearSpan(year, yearEnd) ?: return score
        return if (y in span) score + 25 else score - 20
    }

    /** True when the match needed no typo tolerance. */
    fun isExactish(
        query: ParsedQuery,
        title: Prepared
    ): Boolean {
        if (query.tokens.isEmpty()) return false
        if (title.phrase == query.phrase) return true
        if (title.compact == query.compact) return true
        return query.stems.all { q ->
            title.stems.any { t ->
                t == q || (q.length >= 2 && t.startsWith(q))
            }
        }
    }

    // ---------------------------------------------------------------
    // Ranking + suggestions
    // ---------------------------------------------------------------

    class Scored<T> internal constructor(
        val item: T,
        val score: Int,
        val exactish: Boolean
    )

    /**
     * Rank [items] for [rawQuery]. Empty query returns items in
     * their original order (browse mode). Ties break by
     * [addedAt] descending, then title, so ranking is stable.
     */
    fun <T> rank(
        items: List<T>,
        rawQuery: String,
        titleOf: (T) -> String,
        yearOf: (T) -> Int? = { null },
        yearEndOf: (T) -> Int? = { null },
        addedAtOf: (T) -> Long = { 0L }
    ): List<Scored<T>> {
        val query = parseQuery(rawQuery)
        if (query.isEmpty) {
            return items.map { Scored(it, 0, true) }
        }
        val scored = ArrayList<Scored<T>>()
        for (item in items) {
            val prepared = prepareCached(titleOf(item))
            val s = score(
                query, prepared, yearOf(item), yearEndOf(item)
            ) ?: continue
            scored.add(Scored(item, s, isExactish(query, prepared)))
        }
        return scored.sortedWith(
            compareByDescending<Scored<T>> { it.score }
                .thenByDescending { addedAtOf(it.item) }
                .thenBy { titleOf(it.item).lowercase() }
        )
    }

    /**
     * Real library titles to suggest while typing: best matches,
     * de-duplicated by title, capped. Empty when the query is
     * blank or already an exact title (nothing to suggest).
     */
    fun <T> suggestions(
        items: List<T>,
        rawQuery: String,
        titleOf: (T) -> String,
        yearOf: (T) -> Int? = { null },
        yearEndOf: (T) -> Int? = { null },
        addedAtOf: (T) -> Long = { 0L },
        limit: Int = 6
    ): List<Scored<T>> {
        if (rawQuery.isBlank()) return emptyList()
        val ranked = rank(
            items, rawQuery, titleOf, yearOf, yearEndOf, addedAtOf
        )
        return suggestionsFrom(ranked, titleOf, limit)
    }

    /** Suggestions derived from an existing ranking (no re-scan). */
    fun <T> suggestionsFrom(
        ranked: List<Scored<T>>,
        titleOf: (T) -> String,
        limit: Int = 6
    ): List<Scored<T>> {
        val seen = HashSet<String>()
        val out = ArrayList<Scored<T>>(limit)
        for (entry in ranked) {
            val key = normalize(titleOf(entry.item))
            if (!seen.add(key)) continue
            out.add(entry)
            if (out.size >= limit) break
        }
        return out
    }

    /**
     * "Did you mean" title: the best real title when nothing
     * matched exactly (typo / partial word), else null.
     */
    fun <T> didYouMean(
        items: List<T>,
        rawQuery: String,
        titleOf: (T) -> String,
        yearOf: (T) -> Int? = { null },
        yearEndOf: (T) -> Int? = { null },
        addedAtOf: (T) -> Long = { 0L }
    ): Scored<T>? {
        if (rawQuery.isBlank()) return null
        val ranked = rank(
            items, rawQuery, titleOf, yearOf, yearEndOf, addedAtOf
        )
        return didYouMeanFrom(ranked, rawQuery, titleOf)
    }

    /** Did-you-mean derived from an existing ranking. */
    fun <T> didYouMeanFrom(
        ranked: List<Scored<T>>,
        rawQuery: String,
        titleOf: (T) -> String
    ): Scored<T>? {
        val best = ranked.firstOrNull() ?: return null
        if (best.exactish) return null
        val typed = normalize(rawQuery)
        if (normalize(titleOf(best.item)) == typed) return null
        return best
    }
}
