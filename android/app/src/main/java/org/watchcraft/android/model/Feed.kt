package org.watchcraft.android.model

import kotlinx.serialization.Serializable

/**
 * Candidate counters hung off a [Category] (`types.ts` `CategoryStats`).
 *
 * The TS type has an index signature because the backend maps every candidate status it found; the closed
 * status set is `found`, `enriched`, `accepted`, `rejected` and `error`, so the named fields cover the payload
 * and [HubJson] drops any status a future backend adds.
 */
@Serializable
data class CategoryStats(
    val found: Int? = null,
    val enriched: Int? = null,
    val accepted: Int? = null,
    val rejected: Int? = null,
    val error: Int? = null,
)

/**
 * A playlist / shorts feed / hand-picked list (`types.ts` `Category`).
 *
 * `kind` is `playlist`, `shorts` or `manual`. `last_worked_at` is `null` until the agent works the list.
 */
@Serializable
data class Category(
    val kind: String? = null,
    val id: Long,
    val profile_id: Long,
    val name: String,
    val emoji: String,
    val color: String,
    val brief: String,
    val seed_queries: List<String>,
    val seed_channels: List<String>,
    val include_keywords: List<String>,
    val exclude_keywords: List<String>,
    val min_duration_s: Int,
    val max_duration_s: Int,
    val language: String,
    val max_age_days: Int,
    val target_queue: Int,
    val threshold: Int,
    val priority: Int,
    val kid_safe: Boolean,
    val enabled: Boolean,
    val position: Int,
    val created_at: String? = null,
    val last_worked_at: String? = null,
    val stats: CategoryStats? = null,
)

/**
 * One card of a home row (`types.ts` `HomeItem`).
 *
 * A `continue` row item carries `position_s`; a `category` row item carries the candidate fields
 * (`id`, `score`, `summary`, `reasons`, `status`). Subscription items only carry `video`.
 */
@Serializable
data class HomeItem(
    val video: Video? = null,
    val position_s: Double? = null,
    val category_id: Long? = null,
    val id: Long? = null,
    val score: Double? = null,
    val summary: String? = null,
    val reasons: List<String>? = null,
    val status: String? = null,
    // `GET /feed/latest` only (`types.ts` `LatestItem`): the playlist the video was added to, and when.
    val category: String? = null,
    val emoji: String? = null,
    val color: String? = null,
    val added_at: String? = null,
)

/**
 * One row of `GET /feed/home` (`types.ts` `HomeRow`).
 *
 * `kind` is `continue`, `category` or `subscriptions`; only `category` rows carry `category_id` and `color`.
 * [manual] marks a hand-picked list, which keeps what was watched. [LATEST] is the app's own row: `GET /feed/latest`.
 */
@Serializable
data class HomeRow(
    val kind: String,
    val title: String,
    val emoji: String,
    val color: String? = null,
    val category_id: Long? = null,
    val manual: Boolean = false,
    val items: List<HomeItem>,
) {
    companion object {
        const val LATEST = "latest"
    }
}
