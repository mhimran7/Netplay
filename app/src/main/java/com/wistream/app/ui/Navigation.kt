package com.wistream.app.ui

/**
 * One clean navigation/back system (v0.4.5).
 *
 * Before this, back behaviour was ad-hoc: v0.4.2 had no
 * BackHandler at all (system back finished the activity from
 * Search, Detail, everywhere), and v0.4.3 added a root handler
 * over a hand-rolled destination + stack that could push
 * duplicates, lost the search query on return, and reset on
 * process recreation.
 *
 * Now every screen is a [Destination] in one [NavState] stack
 * and all transitions go through [NavLogic]:
 *  - navigate(): push, with self-push and consecutive-duplicate
 *    guards (double taps cannot stack the same screen twice).
 *  - back(): pop one level; a non-Home tab root goes Home;
 *    only Home root returns null (= exit the app).
 *  - selectTab(): switch tab with a clean stack, so back after
 *    a tab switch is predictable and never revisits stale pages.
 *  - replace(): swap the current screen (next/previous episode)
 *    without growing the stack.
 *
 * Dialogs, bottom sheets and menus are separate windows and
 * consume back first (close themselves); the IME consumes the
 * first back to close the keyboard. The root BackHandler then
 * handles everything else, and the player keeps its own
 * lock/menu-aware handler on top.
 */

enum class Tab(val label: String, val icon: AppIcon) {
    HOME("Home", AppIcon.HOME),
    COLLECTION("Downloads", AppIcon.DOWNLOAD),
    SETTINGS("Settings", AppIcon.SETTINGS)
}

sealed interface Destination {
    data class TabScreen(val tab: Tab) : Destination
    data class Detail(val mediaId: Long) : Destination
    data class Series(val seriesKey: String) : Destination
    data class ServerForm(val serverId: Long?) : Destination
    data object Import : Destination
    data object Search : Destination
    data object WatchLater : Destination
    data object ContinueWatchingAll : Destination
    data object RecentlyAddedAll : Destination
    data object SearchDownloads : Destination
    data class SettingsSubPage(val page: SettingsPage) : Destination
    data class Player(
        val mediaId: Long,
        val sourceId: Long?,
        val localPath: String?,
        val startPositionMs: Long
    ) : Destination

    /** Network Stream playback (saved/recent stream or a
     *  downloaded stream file). */
    data class StreamPlayer(
        val streamId: Long,
        val localPath: String?,
        val startPositionMs: Long
    ) : Destination

    val isPlayer: Boolean
        get() = this is Player || this is StreamPlayer

    val isHomeRoot: Boolean
        get() = this == TabScreen(Tab.HOME)
}

data class NavState(
    val current: Destination = Destination.TabScreen(Tab.HOME),
    val stack: List<Destination> = emptyList()
) {
    /** True only at Home root with nothing behind it: the one
     *  place system back may exit the app. */
    val canExit: Boolean
        get() = current.isHomeRoot && stack.isEmpty()
}

/**
 * Double-back-to-exit at Home root (professional pattern):
 * first back arms exit and shows a hint, a second back
 * within [WINDOW_MS] exits, after that it re-arms.
 */
object DoubleBackLogic {
    const val WINDOW_MS = 2_000L

    /** True when this back press should exit the app. */
    fun shouldExit(lastBackAtMs: Long, nowMs: Long): Boolean =
        lastBackAtMs > 0L && nowMs - lastBackAtMs in 0..WINDOW_MS
}

/**
 * PiP dismiss handling: closing the PiP window stops the
 * activity while pipActive may still be true (Android does
 * not reliably clear it on dismiss), so ON_STOP must always
 * pause. Only a PiP dismiss that interrupted playback arms
 * an auto-resume for when the user returns to the app;
 * normal backgrounding never auto-resumes.
 */
object PipLogic {
    enum class StopAction { PAUSE_ONLY, PAUSE_AND_RESUME_ON_RETURN }

    fun onStop(pipActive: Boolean, wasPlaying: Boolean): StopAction =
        if (pipActive && wasPlaying) {
            StopAction.PAUSE_AND_RESUME_ON_RETURN
        } else {
            StopAction.PAUSE_ONLY
        }
}

object NavLogic {

    fun navigate(state: NavState, next: Destination): NavState {
        // Self-push guard: tapping the same entry twice (or a
        // recomposition re-firing navigation) must not stack
        // the identical screen, or back would appear broken.
        if (next == state.current) return state
        // Navigating to the screen directly behind us is a back,
        // not a new push (keeps the stack free of A-B-A loops
        // for the immediate pair).
        if (next == state.stack.lastOrNull()) {
            return NavState(next, state.stack.dropLast(1))
        }
        return NavState(next, state.stack + state.current)
    }

    /** One level back. Returns null only when back should exit
     *  the app (Home root, empty stack). */
    fun back(state: NavState): NavState? {
        val previous = state.stack.lastOrNull()
        return when {
            previous != null ->
                NavState(previous, state.stack.dropLast(1))
            state.current.isHomeRoot -> null
            // Non-Home tab root (or any orphan screen): back
            // goes Home instead of exiting.
            else -> NavState(Destination.TabScreen(Tab.HOME))
        }
    }

    /** Bottom-bar tab switch: clean stack every time, so back
     *  from a tab root always lands on Home (or exits there). */
    fun selectTab(state: NavState, tab: Tab): NavState =
        NavState(Destination.TabScreen(tab))

    /** Swap current screen without touching the stack
     *  (next/previous episode inside the player). */
    fun replace(state: NavState, next: Destination): NavState =
        if (next == state.current) state
        else state.copy(current = next)

    // ---- process-recreation save/restore (string encoding) ----

    fun encode(state: NavState): List<String> =
        (state.stack + state.current).map { encodeDestination(it) }

    fun decode(saved: List<String>): NavState {
        val destinations = saved.mapNotNull { decodeDestination(it) }
        if (destinations.isEmpty()) return NavState()
        return NavState(
            current = destinations.last(),
            stack = destinations.dropLast(1)
        )
    }

    private fun encodeDestination(d: Destination): String =
        when (d) {
            is Destination.TabScreen -> "tab:${d.tab.name}"
            is Destination.Detail -> "detail:${d.mediaId}"
            is Destination.Series -> "series:${d.seriesKey}"
            is Destination.ServerForm ->
                "serverform:${d.serverId ?: ""}"
            Destination.Import -> "import"
            Destination.Search -> "search"
            Destination.WatchLater -> "watchlater"
            Destination.ContinueWatchingAll -> "continueall"
            Destination.RecentlyAddedAll -> "recentall"
            Destination.SearchDownloads -> "searchdownloads"
            is Destination.SettingsSubPage ->
                "settings:${d.page.name}"
            is Destination.Player ->
                "player:${d.mediaId}:${d.sourceId ?: ""}:" +
                    "${d.startPositionMs}:${d.localPath ?: ""}"
            is Destination.StreamPlayer ->
                "streamplayer:${d.streamId}:" +
                    "${d.startPositionMs}:${d.localPath ?: ""}"
        }

    private fun decodeDestination(s: String): Destination? {
        val kind = s.substringBefore(':')
        val rest = s.substringAfter(':', "")
        return when (kind) {
            "tab" -> Tab.entries.firstOrNull { it.name == rest }
                ?.let { Destination.TabScreen(it) }
            "detail" -> rest.toLongOrNull()
                ?.let { Destination.Detail(it) }
            "series" -> if (rest.isEmpty()) null
                else Destination.Series(rest)
            "serverform" -> Destination.ServerForm(
                rest.toLongOrNull()
            )
            "import" -> Destination.Import
            "search" -> Destination.Search
            "watchlater" -> Destination.WatchLater
            "continueall" -> Destination.ContinueWatchingAll
            "recentall" -> Destination.RecentlyAddedAll
            "searchdownloads" -> Destination.SearchDownloads
            "settings" -> SettingsPage.entries
                .firstOrNull { it.name == rest }
                ?.let { Destination.SettingsSubPage(it) }
            "player" -> {
                val parts = rest.split(':', limit = 4)
                val mediaId = parts.getOrNull(0)?.toLongOrNull()
                if (mediaId == null) null else Destination.Player(
                    mediaId = mediaId,
                    sourceId = parts.getOrNull(1)?.toLongOrNull(),
                    localPath = parts.getOrNull(3)
                        ?.ifEmpty { null },
                    startPositionMs =
                        parts.getOrNull(2)?.toLongOrNull() ?: 0L
                )
            }
            "streamplayer" -> {
                val parts = rest.split(':', limit = 3)
                val streamId = parts.getOrNull(0)?.toLongOrNull()
                if (streamId == null) null
                else Destination.StreamPlayer(
                    streamId = streamId,
                    localPath = parts.getOrNull(2)
                        ?.ifEmpty { null },
                    startPositionMs =
                        parts.getOrNull(1)?.toLongOrNull() ?: 0L
                )
            }
            else -> null
        }
    }
}
