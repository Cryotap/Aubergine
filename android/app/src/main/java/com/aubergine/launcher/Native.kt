package com.aubergine.launcher

/** JNI bridge to the Rust core (libaubergine.so). */
object Native {
    init { System.loadLibrary("aubergine") }

    @JvmStatic external fun init(dataDir: String)

    /** [apps] is "pkg<TAB>label" per line. Returns package ids, best match first, one per line. */
    @JvmStatic external fun rank(query: String, apps: String): String

    @JvmStatic external fun favourites(): String
    @JvmStatic external fun setFavourite(pkg: String, on: Boolean)
    @JvmStatic external fun moveFavourite(pkg: String, to: Int)
    @JvmStatic external fun recordLaunch(pkg: String)
    @JvmStatic external fun recents(): String
    @JvmStatic external fun removeRecent(pkg: String)
    @JvmStatic external fun clearRecents()
    @JvmStatic external fun isSeeded(): Boolean
    @JvmStatic external fun markSeeded()

    /** Pass an id that changes on reboot; a new id clears recents and dismissals. */
    @JvmStatic external fun syncBoot(id: String)
    @JvmStatic external fun dismiss(pkg: String, atMs: Long)
    @JvmStatic external fun dismissedAt(pkg: String): Long
}

/** Splits a newline-separated list from the Rust core. */
fun String.lines2(): List<String> = if (isEmpty()) emptyList() else split('\n').filter { it.isNotEmpty() }
