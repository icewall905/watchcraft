package org.watchcraft.android.data

/**
 * What a page showed the last time it was open, plus whether this visit may simply show it again.
 *
 * @property value the payload as it was stored.
 * @property reuse true on a Back/Forward visit, where `backCache.ts` shows the page as it was instead of
 *   reloading. A normal visit still gets [value] to paint immediately, but has to fetch fresh data.
 */
data class Cached<out T>(val value: T, val reuse: Boolean)

/**
 * Port of `frontend/src/lib/backCache.ts`: the last data each feed page showed, kept across navigations.
 *
 * Its job is the same on a TV: Back from the player renders the home rows again at once, so the scroll
 * position lands on a full-height page instead of a short skeleton, and the focused card is still there.
 *
 * The semantics are the TS module's, exactly:
 *
 * - **What is cached**: whatever a page passes to [put] — in practice the home rows and each category page
 *   (its category plus its candidates), keyed per profile so two viewers never see each other's page.
 * - **When it is reused**: [markNavigation] records whether the visit was a Back/Forward (`popstate`). The
 *   next [take] reports that as [Cached.reuse] and clears the flag, so one Back reuses, and a later reload
 *   on the same page (a tab switch, a retry) fetches fresh data. A `take` that misses clears the flag too,
 *   like `fromBackCache` does.
 * - **What invalidates it**: nothing on its own — no TTL, no size-driven staleness. A page replaces its
 *   entry when it fetches ([FeedRepository.home]), rewrites it after dropping cards locally
 *   (`toBackCache(backKey(), { cat, items })`), and [remove]/[clear] drop it outright.
 *
 * One deliberate difference: the web app keeps these for the life of a tab, while an app process lives for
 * days, so the map is bounded to the [capacity] most recently used pages. A page that fell out simply
 * fetches on its next visit, which is what a normal visit does anyway.
 */
class BackCache(private val capacity: Int = DEFAULT_CAPACITY) {
    /**
     * Access-ordered, so writing or reading an entry moves it to the back and [removeEldestEntry] drops the
     * least recently used page once the map is over [capacity].
     */
    private val entries = object : LinkedHashMap<String, Any>(capacity, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>): Boolean =
            size > capacity
    }

    /** Whether the next [take] is a Back/Forward visit. Set by [markNavigation], cleared by [take]. */
    private var returning = false

    /**
     * Records what kind of navigation is starting the page, the way `markNavigation(type)` does in the
     * layout: true for a Back/Forward (`popstate`), false for a link, a tab switch or a first visit.
     */
    fun markNavigation(returning: Boolean) {
        this.returning = returning
    }

    /**
     * The entry stored under [key], with [Cached.reuse] describing this visit, or `null` when the page was
     * never cached.
     *
     * The key's type is the caller's promise: [FeedRepository] stores one payload shape per key prefix, and
     * reads it back with the same [T].
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> take(key: String): Cached<T>? {
        val reuse = returning
        returning = false
        val value = entries[key] ?: return null
        return Cached(value as T, reuse)
    }

    /** Stores what the page shows now, replacing any earlier entry for [key]. */
    fun put(key: String, value: Any) {
        entries[key] = value
    }

    /** Drops [key] — for a page whose data is known to be gone rather than merely old. */
    fun remove(key: String) {
        entries.remove(key)
    }

    /** Drops every page: a sign-out, a server change or a profile switch. */
    fun clear() {
        entries.clear()
        returning = false
    }

    /** How many pages are held, for tests and for a log line. */
    val size: Int get() = entries.size

    companion object {
        /**
         * How many pages are kept. The home screen plus a handful of category tabs is what Back is for; past
         * that the oldest page is the least likely to be returned to.
         */
        const val DEFAULT_CAPACITY = 16

        private const val LOAD_FACTOR = 0.75f
    }
}
