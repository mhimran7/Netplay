package com.wistream.app.ui

/** Responsive column counts: phone keeps the familiar
 *  3-column poster grid, larger screens get more columns
 *  instead of stretched posters. */
object ResponsiveLogic {
    fun posterColumns(widthDp: Int): Int = when {
        widthDp < 600 -> 3
        widthDp < 840 -> 4
        widthDp < 1200 -> 6
        else -> 8
    }

    fun continueColumns(widthDp: Int): Int = when {
        widthDp < 600 -> 2
        widthDp < 840 -> 3
        else -> 4
    }

}
