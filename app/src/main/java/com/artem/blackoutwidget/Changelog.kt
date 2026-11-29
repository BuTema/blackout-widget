package com.artem.blackoutwidget

import android.content.Context

/**
 * The list of changes per version. It is written in assets/changelog/<language>.md:
 *
 *     ## next            <- CI turns this into "## 1.0.<run>" when it builds
 *     - what changed
 *     ## 1.0.42
 *     - ...
 *
 * The same text is attached to every release, so the update card can show what is new before updating.
 */
object Changelog {
    class Entry(val version: Int, val items: List<String>)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("whatsnew", Context.MODE_PRIVATE)

    /** Entries of a changelog text, newest first as written. "next" is the build that is running. */
    fun parse(text: String, nextVersion: Int = BuildConfig.VERSION_CODE): List<Entry> {
        val entries = mutableListOf<Entry>()
        var version: Int? = null
        var items = mutableListOf<String>()
        fun flush() {
            val v = version
            if (v != null && items.isNotEmpty()) entries.add(Entry(v, items))
            items = mutableListOf()
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("##")) {
                flush()
                val title = line.removePrefix("##").trim()
                version = if (title == "next") nextVersion else title.substringAfterLast('.').toIntOrNull()
            } else if (line.startsWith("- ")) {
                items.add(line.removePrefix("- ").trim())
            }
        }
        flush()
        return entries
    }

    fun load(ctx: Context, language: String): String {
        for (name in listOf(language, "en")) {
            try {
                return ctx.assets.open("changelog/$name.md").bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                // try the next language
            }
        }
        return ""
    }

    /** One bullet per change; several versions are simply listed one after another. */
    fun format(entries: List<Entry>): String = entries.flatMap { it.items }.joinToString("\n") { "• $it" }

    /** What a changelog text holds for versions after [after]. */
    fun newerThan(text: String, after: Int): String = format(parse(text).filter { it.version > after })

    /** The latest few versions, for the "What's new" button. */
    fun recent(ctx: Context, count: Int = 4): String =
        format(parse(load(ctx, L10n.current(ctx))).sortedByDescending { it.version }.take(count))

    /** Fresh install (nothing to tell yet): remember this version as seen. */
    fun markSeen(ctx: Context) {
        prefs(ctx).edit().putInt("seen", BuildConfig.VERSION_CODE).apply()
    }

    /**
     * The changes the user has not seen yet, once, on the first launch of a new version; empty when there are none.
     * Someone who updates from a version before this list existed gets the current version's changes.
     */
    fun unseen(ctx: Context): String {
        val seen = prefs(ctx).getInt("seen", BuildConfig.VERSION_CODE - 1)
        if (seen >= BuildConfig.VERSION_CODE) return ""
        return newerThan(load(ctx, L10n.current(ctx)), seen)
    }
}
