package org.watchcraft.android.ui.common

import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.roundToLong

/**
 * The numbers a card prints — duration, view count, "3 d ago" — ported line for line from
 * `frontend/src/lib/util.ts` so a native card and the same card in the WebView read identically.
 *
 * This is deliberately plain Kotlin: no `Context`, no `Composable`, no clock of its own. [timeAgo] takes the
 * "now" it measures against, so a test pins it and a screen that draws a whole shelf reads the clock once
 * instead of once per card.
 *
 * The web's `fmtCount` returns an en dash (`–`) for a missing count; [count] does the same, and [NO_VALUE]
 * names that character so a screen that wants the same placeholder does not retype it.
 */
object HubFormat {

    /** `fmtCount(null)` on the web: the placeholder a card shows where a number would go. */
    const val NO_VALUE = "–"

    /**
     * `fmtDuration`: `m:ss`, or `h:mm:ss` once there is an hour. Seconds are floored, so 213.0 → `3:33` and
     * 3599.9 → `59:59`. A missing, zero, negative or non-finite duration is `0:00`, as on the web — the
     * caller decides whether to draw the badge at all.
     */
    fun duration(seconds: Double?): String {
        if (seconds == null || seconds <= 0.0 || !seconds.isFinite()) return "0:00"
        val total = seconds.toLong()
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val remainder = total % 60
        return buildString(8) {
            if (hours > 0) {
                append(hours)
                append(':')
                if (minutes < 10) append('0')
            }
            append(minutes)
            append(':')
            if (remainder < 10) append('0')
            append(remainder)
        }
    }

    /**
     * `fmtCount`: `999`, `1.5K`, `15K`, `2M`, `25M`, `1B`. One decimal below ten of a unit, none above it —
     * the web's `toFixed(n >= 1e7 ? 0 : 1)`. `null` is [NO_VALUE].
     */
    fun count(value: Long?): String {
        if (value == null) return NO_VALUE
        return when {
            value >= 1_000_000_000L -> short(value / 1e9, whole = value >= 10_000_000_000L) + "B"
            value >= 1_000_000L -> short(value / 1e6, whole = value >= 10_000_000L) + "M"
            value >= 1_000L -> short(value / 1e3, whole = value >= 10_000L) + "K"
            else -> value.toString()
        }
    }

    /**
     * `timeAgo`: `just now`, `12 min ago`, `3 h ago`, `5 d ago`, `2 mo ago`, `1 y ago`, and an empty string
     * when [isoTimestamp] cannot be read — the web returns `''` there too, so a broken date simply drops out
     * of a card's meta line instead of printing "Invalid Date".
     */
    fun timeAgo(isoTimestamp: String?, nowMillis: Long = System.currentTimeMillis()): String {
        val then = millis(isoTimestamp) ?: return ""
        val elapsed = ((nowMillis - then) / 1000.0).coerceAtLeast(0.0)
        return when {
            elapsed < 45 -> "just now"
            elapsed < 3600 -> "${(elapsed / 60).roundToLong()} min ago"
            elapsed < 86_400 -> "${(elapsed / 3600).roundToLong()} h ago"
            elapsed < 86_400 * 30 -> "${(elapsed / 86_400).roundToLong()} d ago"
            elapsed < 86_400 * 365 -> "${(elapsed / (86_400 * 30)).roundToLong()} mo ago"
            else -> "${(elapsed / (86_400 * 365)).roundToLong()} y ago"
        }
    }

    /**
     * The backend sends naive UTC (`2026-01-02T03:04:05`, microseconds included) and `parseTs` in
     * `util.ts` appends the `Z` JavaScript needs. [OffsetDateTime] wants the same hint, so a timestamp
     * without a zone gets one; a value that still will not parse is `null`, never an exception.
     */
    fun millis(isoTimestamp: String?): Long? {
        if (isoTimestamp.isNullOrEmpty()) return null
        val text = if (HAS_ZONE.containsMatchIn(isoTimestamp)) isoTimestamp else isoTimestamp + "Z"
        return try {
            OffsetDateTime.parse(text).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /**
     * The watched fraction a card's progress bar draws: `position_s / duration_s`, clamped to 0..1.
     *
     * A card hides the bar below 1% (`progress > 0.01` on the web, so a two-second sliver does not look like
     * a bug); [VideoCard] applies that threshold, this only computes the fraction.
     */
    fun progress(positionS: Double?, durationS: Double?): Float {
        if (positionS == null || durationS == null || durationS <= 0.0) return 0f
        return (positionS / durationS).coerceIn(0.0, 1.0).toFloat()
    }

    /** `toFixed(1)` with the web's trailing `.0` removed, or `toFixed(0)` rounded. */
    private fun short(value: Double, whole: Boolean): String {
        if (whole) return value.roundToLong().toString()
        val text = String.format(Locale.ROOT, "%.1f", value)
        return if (text.endsWith(".0")) text.dropLast(2) else text
    }

    /** `/[zZ]|[+-]\d\d:?\d\d$/` from `parseTs`. */
    private val HAS_ZONE = Regex("[zZ]$|[+-]\\d\\d:?\\d\\d$")
}
