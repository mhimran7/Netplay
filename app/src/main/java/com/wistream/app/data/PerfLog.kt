package com.wistream.app.data

import android.util.Log

/**
 * Structured p95 timing logs, local logcat only (v0.7.110).
 * Numbers only: event name, duration, p95, sample count.
 * No server address, title, path or credential is ever
 * logged, nothing leaves the phone, and there is no crash
 * or analytics SDK — Data Safety is unchanged.
 */
object PerfLog {
    private const val TAG = "WiStreamPerf"

    private val libraryLoad = P95Tracker()
    private val scan = P95Tracker()
    private val posterFetch = P95Tracker()

    fun libraryLoaded(durationMs: Long, titleCount: Int) {
        val (p95, n) = libraryLoad.record(durationMs)
        Log.i(
            TAG,
            "event=library_load ms=$durationMs p95=$p95 " +
                "n=$n titles=$titleCount"
        )
    }

    fun scanFinished(durationMs: Long, videoCount: Int) {
        val (p95, n) = scan.record(durationMs)
        Log.i(
            TAG,
            "event=scan ms=$durationMs p95=$p95 " +
                "n=$n videos=$videoCount"
        )
    }

    /** Poster fetches are frequent: log every 20th sample. */
    fun posterFetched(durationMs: Long) {
        val (p95, n) = posterFetch.record(durationMs)
        if (n % 20 == 0) {
            Log.i(
                TAG,
                "event=poster_fetch ms=$durationMs " +
                    "p95=$p95 n=$n"
            )
        }
    }
}
