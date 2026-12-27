package org.watchcraft.android.data

/**
 * Payloads shaped like the Hub's own, so the tests prove the decoding as well as the request: field names,
 * nulls and nesting are the ones `frontend/src/lib/types.ts`, `music/api.ts` and `jellyfin/api.ts` expect to
 * find in the answer.
 *
 * They are the smallest payload that decodes — a `Video` needs a card's columns, a `Category` a list's — with
 * distinctive values where an assertion needs to find one again.
 */
object Fixtures {
    const val VIDEO_ID = "dQw4w9WgXcQ"

    /** A card, as `video_out` sends it. */
    const val VIDEO = """{"id":"dQw4w9WgXcQ","title":"Never Gonna","channel_id":"UC1","channel_name":"Rick Astley","duration_s":213.0,"view_count":1500000000,"like_count":16000000,"thumbnail":"/api/thumb/dQw4w9WgXcQ?q=hq","is_short":false,"is_live":false}"""

    /** `GET /api/video/{id}`: the card plus the detail block. */
    const val VIDEO_DETAIL = """{"id":"dQw4w9WgXcQ","title":"Never Gonna","channel_id":"UC1","channel_name":"Rick Astley","duration_s":213.0,"view_count":1500000000,"like_count":16000000,"thumbnail":"/api/thumb/dQw4w9WgXcQ?q=hq","is_short":false,"is_live":false,"description":"A song.","has_captions":true,"in_categories":[],"history":{"position_s":42.5,"finished":false}}"""

    /** A list (`Category`), as `GET /api/categories` sends it. */
    const val CATEGORY = """{"kind":"playlist","id":3,"profile_id":7,"name":"Cosy","emoji":"🛋️","color":"#ffb547","brief":"quiet things","seed_queries":["lofi"],"seed_channels":[],"include_keywords":[],"exclude_keywords":[],"min_duration_s":60,"max_duration_s":7200,"language":"en","max_age_days":30,"target_queue":10,"threshold":5,"priority":0,"kid_safe":false,"enabled":true,"position":1,"created_at":"2026-01-01T00:00:00Z","last_worked_at":null,"stats":{"accepted":2}}"""

    /** One candidate row, as `GET /api/feed/category/{id}` sends it. */
    val CANDIDATE = """{"id":11,"category_id":3,"status":"accepted","source":"search","score":0.8,"summary":"A calm one","reasons":["matches the brief"],"red_flags":[],"tags":["music"],"error":"","created_at":"2026-01-02T03:04:05Z","judged_at":"2026-01-02T03:05:05Z","video":$VIDEO}"""

    /** One home row: the `category` kind, whose items carry a card and a candidate id. */
    val HOME_ROW = """{"kind":"category","title":"Cosy","emoji":"🛋️","color":"#ffb547","category_id":3,"items":[{"video":$VIDEO,"id":11,"category_id":3}]}"""

    /** `GET /api/feed/latest`: the same video, as a new pick on another playlist. */
    val LATEST = """[{"video":$VIDEO,"category_id":5,"category":"Science","emoji":"🔬","color":"#3ad6a8","score":0.9,"summary":"Fresh","added_at":"2025-12-31T23:59:00"}]"""

    /** A short feed: a `Category` with the six server-side counters spliced on top. */
    val SHORTS_FEED = """{"kind":"shorts","id":9,"profile_id":7,"name":"Clips","emoji":"🎬","color":"#3ad6a8","brief":"","seed_queries":[],"seed_channels":[],"include_keywords":[],"exclude_keywords":[],"min_duration_s":5,"max_duration_s":60,"language":"en","max_age_days":7,"target_queue":50,"threshold":5,"priority":0,"kid_safe":true,"enabled":true,"position":2,"created_at":"2026-01-01T00:00:00Z","last_worked_at":null,"stats":{"accepted":4},"ready_count":4,"pending_count":1,"error_count":0,"caption_ready_count":2,"caption_pending_count":1,"caption_error_count":0}"""

    /** `GET /api/shorts`: one page of clips. */
    val SHORTS_PAGE = """{"items":[$CANDIDATE],"total":1,"next_offset":null}"""

    /** `GET /api/channel/{ref}`. */
    val CHANNEL = """{"channel":{"id":"UC1","name":"Rick Astley","handle":"@RickAstleyYT","avatar":"/api/channel/UC1/avatar","subscribed":true,"blocked":false},"videos":[$VIDEO]}"""

    /** A household profile. */
    const val PROFILE = """{"id":1,"role":"adult","name":"Ana","emoji":"🦊","color":"#ffb547","prefs":{},"created_at":"2026-01-01T00:00:00Z","pin_required":false,"pin_locked":false}"""

    /** `GET /api/auth/status` in accounts mode, signed in. */
    const val AUTH_STATUS = """{"mode":"accounts","bootstrap":false,"active":"acct-public-1","account":{"id":1,"public_id":"acct-public-1","username":"ana","role":"admin"},"accounts":[{"public_id":"acct-public-1","username":"ana","role":"admin","active":true}]}"""

    /** One row of `GET /api/history`: `HistoryEntry` with its card spliced on. */
    val HISTORY_ROW = """{"video_id":"dQw4w9WgXcQ","position_s":42.5,"duration_s":213.0,"finished":false,"updated_at":"2026-01-03T10:00:00Z","category_id":3,"video":$VIDEO}"""

    /** A track, as `music/api.ts` `Track` shapes it. */
    const val MUSIC_TRACK = """{"video_id":"kXYiU_JCYtU","title":"Roygbiv","artist":"Boards of Canada","artist_id":"UC1","views":1000,"duration_s":150.0,"thumbnail":"/api/thumb/kXYiU_JCYtU?q=hq","fav":true}"""

    /** `GET /api/music/home`. */
    val MUSIC_HOME = """{"favorites":{"tracks":[$MUSIC_TRACK],"artists":[{"name":"Boards of Canada","artist_id":"UC1","key":"boards"}],"disliked":[],"less":[]},"mixes":[],"recent":[$MUSIC_TRACK],"recent_mixes":[],"ai":true,"curators":[{"key":"nova","name":"Nova","emoji":"🛰️","color":"#3ad6a8","taste":"ambient"}],"moods":[],"offline":{"wanted":3,"saved":2,"pending":1}}"""

    /** One mix, without its tracks: the shape `GET /api/music/mixes` sends. */
    const val MUSIC_MIX = """{"id":5,"name":"Late night","kind":"seed","emoji":"🌙","description":"slow","curator":"nova","curator_name":"Nova","color":"#3ad6a8","blurb":"for the small hours","seed_video_id":"kXYiU_JCYtU","status":"ready","error":"","count":12,"created_at":1767225600,"refreshed_at":1767225600,"last_played_at":0,"covers":["/api/thumb/kXYiU_JCYtU?q=hq"]}"""

    /** `GET /api/music/lyrics/{videoId}`. */
    const val LYRICS = """{"video_id":"kXYiU_JCYtU","status":"found","source":"lrclib","synced":true,"lines":[{"t":1.5,"end":3.0,"text":"hello","words":[{"t":1.5,"text":"hello"}]}],"plain":"hello","offset_ms":0,"rate":1.0,"offset_source":"auto","duration":150.0}"""

    /** `GET /api/jellyfin/status`. */
    const val JF_STATUS = """{"configured":true,"allowed":true,"linked":true,"user_name":"ana","is_admin":false,"server_name":"jelly","version":"10.10.0"}"""

    /** A Jellyfin item, here a film. */
    const val JF_ITEM = """{"id":"a1b2c3","name":"Heat","type":"Movie","collection_type":null,"year":1995,"overview":"Cops.","runtime_s":10260.0,"official_rating":"R","community_rating":8.3,"genres":["Crime"],"is_folder":false,"child_count":null,"unplayed":null,"played":false,"favorite":true,"position_s":0.0,"progress":0.0,"image":"/api/jellyfin/img/a1b2c3","thumb":null,"backdrop":null,"playable":true}"""

    /** `GET /api/jellyfin/home`. */
    val JF_HOME = """{"resume":[$JF_ITEM],"next_up":[],"views":[$JF_ITEM],"latest":[{"view":$JF_ITEM,"items":[$JF_ITEM]}]}"""

    /** `POST /api/jellyfin/items/{id}/play`. */
    val JF_PLAY = """{"session":"tok-abc","method":"DirectPlay","kind":"file","url":"/api/jellyfin/stream/x","start_s":0.0,"duration_s":10260.0,"audio":[],"subtitles":[],"audio_index":0,"subtitle_index":null,"transcode_reasons":[],"item":$JF_ITEM,"next":null}"""

    /** `GET /api/jellyfin/trailer/{videoId}`. */
    const val TRAILER = """{"status":"ready","progress":1.0,"error":"","url":"/api/jellyfin/trailer/tok/file"}"""

    /** A `VideoRef` that is only an id: a history row whose video row is gone. */
    const val BARE_VIDEO_REF = """{"id":"dQw4w9WgXcQ"}"""
}
