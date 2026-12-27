package org.watchcraft.android.ui.home

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.watchcraft.android.data.FeedRepository
import org.watchcraft.android.data.HistoryRepository
import org.watchcraft.android.ui.common.ErrorState
import org.watchcraft.android.ui.common.FocusCard
import org.watchcraft.android.ui.common.HeroBanner
import org.watchcraft.android.ui.common.HubButton
import org.watchcraft.android.ui.common.HubMetrics
import org.watchcraft.android.ui.common.LoadingShimmer
import org.watchcraft.android.ui.common.ShelfRow
import org.watchcraft.android.ui.common.VideoCardModel
import org.watchcraft.android.ui.theme.HubDeviceClass
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme
import java.time.LocalTime

/**
 * The Screen — the home feed, the first thing a television draws (`/`, `routes/+page.svelte`).
 *
 * ### What it draws
 *
 * The hero (the top pick of the first playlist that has one), a Today shelf and a scouts shelf as plain cards
 * that open their web pages, then one [ShelfRow] per feed row: `continue`, one per playlist, subscriptions.
 * Loading, empty and failed all have a state of their own, and every one of them keeps something focusable on
 * screen — a D-pad user must never land on a page with no ring.
 *
 * ### Focus, which is the acceptance
 *
 * Two requirements, and they pull in opposite directions:
 *
 * - **cold start**: the ring starts on the hero's Play button, like the web's `autofocus` on `#hero-play`;
 * - **back from the player**: it starts on the exact card that was focused when playback began.
 *
 * Both are one `LaunchedEffect` below. What makes the second one work is the order of two things that are easy
 * to get backwards: the *vertical* scroll position is the outer `LazyColumn`'s own saveable state, so it is
 * restored by the first composition; the *card* inside a row is [rememberSaveable] here and handed to
 * [ShelfRow] as `restoreFocusTo`. A row that is not composed cannot restore anything — which is why
 * [HomeViewModel] seeds itself from the back cache synchronously: with the rows in the first composition, the
 * list restores its offset against the real page, not against a page of skeletons that would clamp it to the top.
 *
 * On a phone there is no focus to restore (Compose's `clickable` only takes focus outside touch mode); the scroll
 * position alone is what puts the viewer back where they were.
 *
 * ### The card menu
 *
 * Holding OK on a focused card opens it: *not interested* (drop it here and from the back cache), *seen it*
 * (`POST /api/history/seen`, then drop), and *save offline* when the caller supplies [onSaveOffline] — the
 * download endpoint is not in `HubApi` (N-05) yet, so it is a port rather than a call this screen invents.
 *
 * The gesture is [HoldToOpen]: the Google TV remote has no MENU key, so holding the D-pad centre is the long
 * press a viewer has; a MENU key is listened for as well, for remotes that have one. The handler sits on a
 * *row*, not on the screen, so a hold on the hero, on a link card or on the retry opens nothing: only a card has
 * a menu. That is also why a row has no "See all" button in its header — a focusable there would make the hold
 * ambiguous. Touch has its own path: [ShelfRow]'s `onItemLongClick` is handed `onOpenMenu` here, so a press held on
 * a card opens the same menu without a remote in hand.
 *
 * @param state what [HomeViewModel] holds.
 * @param onPlay a card or the hero's Play: the video and the list it came from (`/watch/{id}?c={category_id}`).
 * @param onOpenCategory the hero's "All of …" button (`/category/{id}`).
 * @param onOpenWeb a page this build has no native screen for — `/today`, `/team`, `/scout-report`, `/agent`.
 *   The caller maps it to `Route.Web` or to N-08's fallback; this screen never builds a WebView.
 * @param onDismiss "not interested", by card id.
 * @param onMarkSeen "seen it", by card id.
 * @param onRetry the error strip's button.
 * @param onNoticeShown the one-line notice has been on screen long enough to read.
 * @param onSaveOffline the menu's third action, or `null` while there is no download call in the API surface.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onPlay: (videoId: String, categoryId: Long?) -> Unit,
    onOpenCategory: (categoryId: Long) -> Unit,
    onOpenWeb: (path: String) -> Unit,
    onDismiss: (cardId: String) -> Unit,
    onMarkSeen: (cardId: String) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    onNoticeShown: () -> Unit = {},
    onSaveOffline: ((cardId: String) -> Unit)? = null,
    onCardFocused: (cardId: String) -> Unit = {},
) {
    val content = state.content
    val listState = rememberLazyListState()

    // The two saves that survive the player being pushed and popped — and process death.
    var lastFocused by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreTo by rememberSaveable { mutableStateOf<String?>(null) }

    // The newest video on the stage: whichever card of the latest row had focus last.
    var staged by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    var menuCardId by remember { mutableStateOf<String?>(null) }

    val heroFocus = remember { FocusRequester() }
    val welcomeFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    val menuCard = menuCardId?.let { id -> content?.card(id) }

    /**
     * Hands the ring to the dropped card's neighbour *before* the drop lands: a card that is about to leave the
     * composition cannot keep focus. When the row has no other card there is no neighbour, the row draws its
     * empty message, and the next key press starts from the hero.
     */
    fun focusAfterDropping(cardKey: String) {
        val card = content?.card(cardKey) ?: return
        restoreTo = content?.neighbourOf(card)
    }

    // ---- where the ring starts, once per composition entry ------------------------------------------
    LaunchedEffect(content != null, state.failed) {
        val loaded = content
        if (loaded == null) {
            if (state.failed) {
                // Nothing to draw but the failure: the retry is the only thing to press.
                withFrameNanos { }
                retryFocus.requestFocusOrIgnore()
            }
            return@LaunchedEffect
        }
        val remembered = lastFocused?.let { state.moved[it] ?: it }
        if (remembered != null && loaded.card(remembered) != null) {
            // Back from the player: the row that owns it scrolls it into view and takes the ring there.
            restoreTo = remembered
            return@LaunchedEffect
        }
        withFrameNanos { }
        when {
            loaded.latest != null -> restoreTo = loaded.cards.first { it.sectionKey == loaded.latest.key }.key
            loaded.hero != null -> heroFocus.requestFocusOrIgnore()
            loaded.cards.isNotEmpty() -> restoreTo = loaded.cards.first().key
            else -> welcomeFocus.requestFocusOrIgnore()
        }
    }

    // A watched card can leave while it holds the ring: the save the player sent on its way out answers a moment later.
    LaunchedEffect(state.moved) {
        val next = lastFocused?.let { state.moved[it] } ?: return@LaunchedEffect
        if (content?.card(next) != null) {
            lastFocused = next
            restoreTo = next
        }
    }

    LaunchedEffect(state.notice) {
        if (state.notice == null) return@LaunchedEffect
        delay(NOTICE_VISIBLE_MS)
        onNoticeShown()
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        // The hero slot is also the loading slot and the welcome slot: one item, three states, so the list's
        // own keys — and therefore its saved scroll offset — do not move when the feed arrives.
        if (!(state.failed && content == null)) {
            item(key = HomeListKey.Hero) {
                HeroSlot(
                    content = content,
                    staged = staged,
                    heroFocus = heroFocus,
                    welcomeFocus = welcomeFocus,
                    onPlay = onPlay,
                    onOpenCategory = onOpenCategory,
                    onOpenWeb = onOpenWeb,
                )
            }
        }
        val latest = content?.latest
        if (latest != null) {
            item(key = HomeListKey.Latest) {
                HomeSectionRow(
                    section = latest,
                    content = content,
                    restoreTo = restoreTo,
                    onRestoreHandled = { restoreTo = null },
                    onCardFocused = { id ->
                        lastFocused = cardKey(latest.key, id)
                        staged = id
                        onCardFocused(id)
                        // Focus only scrolls the card into view; its title and reason are above it.
                        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                            scope.launch { withFrameNanos { }; listState.animateScrollToItem(0) }
                        }
                    },
                    onOpenMenu = { id -> menuCardId = cardKey(latest.key, id) },
                    onPlay = onPlay,
                    cardWidth = HubMetrics.cardWidth(HubTheme.deviceClass) * LATEST_CARD_SCALE,
                )
            }
        }
        if (state.failed) {
            item(key = HomeListKey.Error) {
                ErrorState(
                    message = "Could not load your rows. Check that the server is running, then try again.",
                    onRetry = onRetry,
                    retryFocusRequester = retryFocus,
                )
            }
        }
        val notice = state.notice
        if (notice != null) {
            item(key = HomeListKey.Notice) { NoticeBand(notice) }
        }
        item(key = HomeListKey.Today) {
            HomeLinkShelf(
                title = "Today",
                emoji = "📰",
                accent = HubTheme.colors.accent,
                links = TodayLinks,
                onOpen = onOpenWeb,
            )
        }
        item(key = HomeListKey.Scouts) {
            HomeLinkShelf(
                title = "Your scouts",
                emoji = "🔭",
                accent = HubTheme.colors.info,
                links = ScoutLinks,
                onOpen = onOpenWeb,
            )
        }
        if (content == null) {
            item(key = HomeListKey.LoadingOne) { LoadingRows() }
            item(key = HomeListKey.LoadingTwo) { LoadingRows() }
        }
        items(items = content?.rows.orEmpty(), key = { it.key }) { section ->
            HomeSectionRow(
                section = section,
                content = content,
                restoreTo = restoreTo,
                onRestoreHandled = { restoreTo = null },
                onCardFocused = { id ->
                    lastFocused = cardKey(section.key, id)
                    onCardFocused(id)
                },
                onOpenMenu = { id -> menuCardId = cardKey(section.key, id) },
                onPlay = onPlay,
            )
        }
    }

    val openMenu = menuCard
    if (openMenu != null) {
        HomeCardMenu(
            title = openMenu.title,
            onDismissRequest = { menuCardId = null },
            onNotInterested = {
                menuCardId = null
                focusAfterDropping(openMenu.key)
                onDismiss(openMenu.id)
            },
            onSeen = {
                menuCardId = null
                focusAfterDropping(openMenu.key)
                onMarkSeen(openMenu.id)
            },
            onSaveOffline = onSaveOffline?.let { save ->
                {
                    menuCardId = null
                    focusAfterDropping(openMenu.key)
                    save(openMenu.id)
                }
            },
        )
    }
}

/**
 * [HomeScreen] with its state: the one call the navigation seam makes.
 *
 * `HubNavHost` draws it at `Patterns.Home` with the container's values (`ui/nav`'s `HubContent`): the feed and
 * history repositories over the live client, the profile the rows are shaped for, and the Hub's origin for
 * thumbnails. The view model is keyed by profile and server, so a profile switch or a change of server builds a
 * fresh feed instead of showing one household's rows to another.
 *
 * @param feed N-05's repository, with the shared `BackCache` the container owns.
 * @param history for the menu's "Seen it".
 * @param warmVideo `PlayerController::warm` (N-15). The hero and one card per row are warmed after the first
 *   frame; see [HomePrefetch].
 */
@Composable
fun HomeRoute(
    feed: FeedRepository,
    history: HistoryRepository,
    profileId: Long?,
    baseUrl: String,
    onOpenWatch: (videoId: String, categoryId: Long?) -> Unit,
    onOpenCategory: (categoryId: Long) -> Unit,
    onOpenWeb: (path: String) -> Unit,
    modifier: Modifier = Modifier,
    warmVideo: (videoId: String, force: Boolean) -> Unit = { _, _ -> },
    onSaveOffline: ((cardId: String) -> Unit)? = null,
) {
    val viewModel = viewModel<HomeViewModel>(
        key = "home|${profileId ?: ""}|$baseUrl",
        factory = viewModelFactory {
            initializer { HomeViewModel(feed, history, profileId, baseUrl, warmVideo) }
        },
    )
    val state by viewModel.state.collectAsState()
    // The view model outlives this screen (the player is pushed on top of home): it stops prefetching while the
    // screen is not shown, so a warm never competes with the video being started. "Shown" is the back-stack
    // entry's lifecycle (STARTED while home is the top destination), not this composition: on the TV the plan kept
    // running under the player although the composition had been left. Keyed on the view model so a profile switch
    // flags the new one, not the one it replaced.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(viewModel, lifecycleOwner) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            android.util.Log.d("HubPlay", "home $event")
            viewModel.setVisible(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            viewModel.setVisible(false)
        }
    }
    HomeScreen(
        state = state,
        onPlay = onOpenWatch,
        onOpenCategory = onOpenCategory,
        onOpenWeb = onOpenWeb,
        onDismiss = viewModel::dismiss,
        onMarkSeen = viewModel::markSeen,
        modifier = modifier,
        onRetry = viewModel::refresh,
        onNoticeShown = viewModel::noticeShown,
        onSaveOffline = onSaveOffline,
        onCardFocused = viewModel::cardFocused,
    )
}

/**
 * The hero item: the top pick, its skeleton while the feed is on its way, or the welcome block when the feed has
 * no pick to make — `{#if hero} … {:else} …` in `routes/+page.svelte`.
 */
@Composable
private fun HeroSlot(
    content: HomeContent?,
    staged: String?,
    heroFocus: FocusRequester,
    welcomeFocus: FocusRequester,
    onPlay: (videoId: String, categoryId: Long?) -> Unit,
    onOpenCategory: (categoryId: Long) -> Unit,
    onOpenWeb: (path: String) -> Unit,
) {
    val hero = content?.hero
    val latest = content?.latest
    when {
        // On a television the row under it has the ring and OK plays, so the stage needs no button of its own.
        hero != null && latest != null -> {
            val id = staged?.takeIf { it in content.stages } ?: hero.videoId
            val tv = HubTheme.deviceClass == HubDeviceClass.TV
            HeroBanner(
                model = content.stages.getValue(id),
                onPlay = if (tv) null else ({ onPlay(id, content.card(cardKey(latest.key, id))?.categoryId) }),
                height = if (tv) STAGE_HEIGHT_TV else HubMetrics.heroHeight(HubTheme.deviceClass),
                textLines = if (tv) 2 else 3,
            )
        }

        hero != null -> HeroBanner(
            model = hero.model,
            onPlay = { onPlay(hero.videoId, hero.categoryId) },
            onOpenList = hero.categoryId?.let { id -> { onOpenCategory(id) } },
            playFocusRequester = heroFocus,
        )

        content == null -> HeroBanner(model = null, onPlay = {}, playFocusRequester = null)
        else -> HomeWelcome(content = content, focusRequester = welcomeFocus, onOpenWeb = onOpenWeb)
    }
}

/**
 * The empty feed: the greeting, what the curator is doing, and one button that is worth pressing.
 *
 * The web's version knows the profile's name and its permissions (`session.profile`, `session.allows`); a native
 * screen has neither yet, so the greeting carries no name and the buttons are the two pages that explain
 * themselves — the agent's activity, and the web app's playlist editor.
 */
@Composable
private fun HomeWelcome(
    content: HomeContent,
    focusRequester: FocusRequester,
    onOpenWeb: (String) -> Unit,
) {
    val colors = HubTheme.colors
    val gutter = HubMetrics.gutter(HubTheme.deviceClass)
    val hour = remember { LocalTime.now().hour }
    val noPlaylists = content.isEmpty
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HubMetrics.heroHeight(HubTheme.deviceClass))
            .padding(horizontal = gutter, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.width(8.dp).height(8.dp).background(colors.accent, HubShapes.pill))
            Text(
                text = greeting(hour),
                style = HubTheme.typography.labelLarge,
                color = colors.textMuted,
            )
        }
        Text(
            text = if (noPlaylists) "Tell the AI what you like to watch" else "Your curator is on it",
            style = HubTheme.typography.headlineMedium,
            color = colors.text,
        )
        Text(
            text = if (noPlaylists) {
                "Create a playlist like \"Science for kids\" or \"Woodworking\". The curator searches " +
                    "YouTube slowly in the background, reads transcripts and comments, and only keeps " +
                    "videos that fit."
            } else {
                "No picks yet. The AI checks each video before it shows up here, so the first ones take " +
                    "a few minutes."
            },
            modifier = Modifier.widthIn(max = 640.dp),
            style = HubTheme.typography.bodyLarge,
            color = colors.textMuted,
        )
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HubButton(
                label = if (noPlaylists) "Create a playlist" else "Watch the AI work",
                onClick = { onOpenWeb(if (noPlaylists) NewPlaylistPath else "/agent") },
                primary = true,
                focusRequester = focusRequester,
            )
            HubButton(
                label = if (noPlaylists) "Search instead" else "Search",
                onClick = { onOpenWeb("/search") },
            )
        }
    }
}

/**
 * A shelf of cards that go somewhere else — the web's `TodayCard` and `ScoutsShelf`, reduced to what a native
 * screen can honestly show without their endpoints (`/hub/today` and `/hub/team` are not in `HubApi`).
 *
 * They are link cards, not video cards: a still would promise a video and there is none, so the card is a
 * [FocusCard] with a caption, the way the web's own `.today-card` is a piece of furniture rather than a card.
 */
@Composable
private fun HomeLinkShelf(
    title: String,
    emoji: String,
    accent: Color,
    links: List<HomeLink>,
    onOpen: (String) -> Unit,
    state: LazyListState = rememberLazyListState(),
) {
    val deviceClass = HubTheme.deviceClass
    val gutter = HubMetrics.gutter(deviceClass)
    val cardWidth = HubMetrics.cardWidth(deviceClass) * LINK_CARD_SCALE
    Column(modifier = Modifier.padding(bottom = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.width(6.dp).height(22.dp).background(accent, HubShapes.pill))
            Text(
                text = "$emoji  $title",
                style = HubTheme.typography.titleMedium,
                color = HubTheme.colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            state = state,
            contentPadding = PaddingValues(horizontal = gutter, vertical = HubMetrics.focusRoom),
            horizontalArrangement = Arrangement.spacedBy(HubMetrics.gap(deviceClass)),
        ) {
            items(items = links, key = { it.path }) { link ->
                HomeLinkCard(
                    link = link,
                    accent = accent,
                    width = cardWidth,
                    onClick = { onOpen(link.path) },
                )
            }
        }
    }
}

@Composable
private fun HomeLinkCard(
    link: HomeLink,
    accent: Color,
    width: Dp,
    onClick: () -> Unit,
) {
    val colors = HubTheme.colors
    FocusCard(onClick = onClick, modifier = Modifier.width(width)) {
        Column(
            modifier = Modifier
                .background(colors.surface, HubShapes.card)
                .border(1.dp, accent.copy(alpha = 0.45f), HubShapes.card)
                .padding(16.dp)
                .heightIn(min = 118.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = link.label,
                style = HubTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = link.title,
                style = HubTheme.typography.titleMedium,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = link.detail,
                style = HubTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * One feed row, its empty message, and the hold gesture that opens a card's menu.
 *
 * The gesture lives here rather than on the screen so that it can only ever act on *this* row's card: key events
 * bubble from the focused node up its ancestors, so a hold on the hero or on a link card never reaches a row.
 */
@Composable
private fun HomeSectionRow(
    section: HomeSection,
    content: HomeContent?,
    restoreTo: String?,
    onRestoreHandled: () -> Unit,
    onCardFocused: (String) -> Unit,
    onOpenMenu: (cardId: String) -> Unit,
    onPlay: (videoId: String, categoryId: Long?) -> Unit,
    cardWidth: Dp = HubMetrics.cardWidth(HubTheme.deviceClass),
) {
    val accent = section.accent ?: accentFor(section.kind)
    // Not `rememberSaveable`: the card focus that has to survive the player is the screen's `lastFocused`, and a
    // menu that was open when the process died has no business reopening.
    var focusedCard by remember(section.key) { mutableStateOf<String?>(null) }
    var holding by remember(section.key) { mutableStateOf(false) }
    val hold = remember(section.key) { HoldToOpen() }

    LaunchedEffect(holding) {
        if (!holding) return@LaunchedEffect
        delay(HoldToOpen.THRESHOLD_MS)
        if (hold.elapsed(SystemClock.elapsedRealtime())) {
            hold.opened()
            focusedCard?.let(onOpenMenu)
        }
    }

    Column(
        modifier = Modifier.onPreviewKeyEvent { event ->
            homeKeyEvent(
                event = event,
                hold = hold,
                openMenu = { focusedCard?.let(onOpenMenu) },
                setHolding = { holding = it },
            )
        },
    ) {
        ShelfRow(
            title = section.title,
            items = section.cards,
            onItemClick = { model: VideoCardModel ->
                onPlay(model.id, content?.card(cardKey(section.key, model.id))?.categoryId ?: section.categoryId)
            },
            // The same menu the D-pad's hold opens, on the card itself: `HoldToOpen` above is the remote's gesture,
            // and on a phone there is no held D-pad centre, so without this a touch user had no way in.
            onItemLongClick = { model -> onOpenMenu(model.id) },
            emoji = section.emoji,
            accent = accent,
            badge = section.badge,
            // Only this row's own card: the same video may sit in another row too.
            restoreFocusTo = section.cards.firstOrNull { cardKey(section.key, it.id) == restoreTo }?.id,
            cardWidth = cardWidth,
            onRestoreHandled = onRestoreHandled,
            onItemFocused = { id ->
                focusedCard = id
                onCardFocused(id)
            },
        )
        val message = section.emptyMessage
        if (section.cards.isEmpty() && message != null) {
            Text(
                text = message,
                modifier = Modifier.padding(
                    start = HubMetrics.gutter(HubTheme.deviceClass) + 14.dp,
                    end = HubMetrics.gutter(HubTheme.deviceClass),
                    top = HubMetrics.focusRoom / 2,
                ),
                style = HubTheme.typography.bodyMedium,
                color = HubTheme.colors.textMuted,
            )
        }
    }
}

/** The skeleton a first load shows: two rows of card-shaped placeholders, like the web's `.sk-row`. */
@Composable
private fun LoadingRows() {
    val deviceClass = HubTheme.deviceClass
    val width = HubMetrics.cardWidth(deviceClass)
    val height = HubMetrics.thumbHeight(width)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = HubMetrics.gutter(deviceClass), top = 20.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(HubMetrics.gap(deviceClass)),
    ) {
        repeat(SKELETON_CARDS) {
            LoadingShimmer(Modifier.width(width).height(height + 40.dp), shape = HubShapes.card)
        }
    }
}

/** One line at the top of the page: the result of an action, saying what happened. */
@Composable
private fun NoticeBand(text: String) {
    val gutter = HubMetrics.gutter(HubTheme.deviceClass)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(6.dp).height(18.dp).background(HubTheme.colors.ok, HubShapes.pill))
        Text(
            text = text,
            style = HubTheme.typography.bodyMedium,
            color = HubTheme.colors.textMuted,
        )
    }
}

/**
 * The focused card's menu: three sentences a viewer can act on, as a dialog so Back closes it and the ring comes
 * back to the card it was on.
 *
 * A [Dialog] rather than a bottom sheet on purpose — on a television a sheet sliding up from the bottom is a
 * phone idiom, and a dialog is the shape Compose gives a focus-trapping overlay for free.
 */
@Composable
private fun HomeCardMenu(
    title: String,
    onDismissRequest: () -> Unit,
    onNotInterested: () -> Unit,
    onSeen: () -> Unit,
    onSaveOffline: (() -> Unit)?,
) {
    val colors = HubTheme.colors
    val firstAction = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        firstAction.requestFocusOrIgnore()
    }
    Dialog(onDismissRequest = onDismissRequest) {
        Column(
            modifier = Modifier
                .widthIn(min = 300.dp, max = 520.dp)
                .background(colors.surface, HubShapes.panel)
                .border(1.dp, colors.lineStrong, HubShapes.panel)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = HubTheme.typography.titleMedium,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            HubButton(
                label = "Not interested",
                onClick = onNotInterested,
                primary = true,
                focusRequester = firstAction,
            )
            HubButton(label = "Seen it", onClick = onSeen)
            if (onSaveOffline != null) {
                HubButton(label = "Save offline", onClick = onSaveOffline)
            }
            Text(
                text = "Back closes this.",
                style = HubTheme.typography.bodySmall,
                color = colors.textFaint,
            )
        }
    }
}

/**
 * The key handling for a card's menu: a MENU key press, or a press-and-hold of the D-pad centre.
 *
 * A card's `clickable` fires on the key *up*, so a hold has to swallow that release — [HoldToOpen.up] says
 * whether it must, and returning `true` from the preview handler is what stops the click from opening the player.
 * Nothing else is consumed, so short presses and the row's own scrolling behave as they did.
 */
private fun homeKeyEvent(
    event: KeyEvent,
    hold: HoldToOpen,
    openMenu: () -> Unit,
    setHolding: (Boolean) -> Unit,
): Boolean {
    val center = event.key == Key.DirectionCenter || event.key == Key.Enter
    return when {
        event.key == Key.Menu && event.type == KeyEventType.KeyDown -> {
            openMenu()
            true
        }

        center && event.type == KeyEventType.KeyDown -> {
            if (hold.down(SystemClock.elapsedRealtime())) setHolding(true)
            false
        }

        center && event.type == KeyEventType.KeyUp -> {
            setHolding(false)
            hold.up()
        }

        else -> false
    }
}

/**
 * A row's colour when the server gave it none: the web's `var(--accent)` for `continue` and `category` rows, and
 * `var(--info)` for anything that renders like subscriptions. `@Composable` because it reads the theme.
 */
@Composable
private fun accentFor(kind: HomeRowKind): Color = when (kind) {
    HomeRowKind.Latest, HomeRowKind.Continue, HomeRowKind.Category -> HubTheme.colors.accent
    HomeRowKind.Other -> HubTheme.colors.info
}

/** `$derived.by`'s greeting, without the profile's name (`session.profile` is not native yet). */
private fun greeting(hour: Int): String = when {
    hour < 5 -> "Late night"
    hour < 12 -> "Good morning"
    hour < 18 -> "Good afternoon"
    else -> "Good evening"
}

/** [FocusRequester.requestFocus] that tolerates a node that is not composed — a preview, or a lost frame. */
private fun FocusRequester.requestFocusOrIgnore() {
    try {
        requestFocus()
    } catch (_: IllegalStateException) {
        // The node is not in the tree (yet): nothing to focus, and no reason to fail the frame.
    }
}

/** A link card's copy: the small caption, the title, and one line about where it goes. */
@Immutable
private data class HomeLink(
    val label: String,
    val title: String,
    val detail: String,
    val path: String,
)

private const val NOTICE_VISIBLE_MS = 4_000L
private const val SKELETON_CARDS = 4

/** The stage and its row fit one television screen together (540 dp). */
private val STAGE_HEIGHT_TV = 236.dp
private const val LATEST_CARD_SCALE = 0.8f

/**
 * 1.4× a video card's width: wide enough for three lines of copy, and narrow enough that the 1.06 focus scale
 * (3% a side) stays inside [HubMetrics.focusRoom] instead of being clipped by the row.
 */
private const val LINK_CARD_SCALE = 1.4f

/** `/settings?tab=categories&new=1`: the web's "Create a playlist", which has no native screen in 0.2.0. */
private const val NewPlaylistPath = "/settings?tab=categories&new=1"

private val TodayLinks = listOf(
    HomeLink(
        label = "A considered read for today",
        title = "Today, at your pace",
        detail = "Stories, reads and lighter moments, picked for you",
        path = "/today",
    ),
)

private val ScoutLinks = listOf(
    HomeLink(
        label = "Your scouts",
        title = "View activity",
        detail = "What every scout is working on right now",
        path = "/team",
    ),
    HomeLink(
        label = "Your scouts",
        title = "Scout Report",
        detail = "What they found, and why it is worth your time",
        path = "/scout-report",
    ),
)

/** The list keys of the items that are not feed rows: stable strings, so a reload keeps their scroll position. */
private object HomeListKey {
    const val Hero = "home:hero"
    const val Latest = "home:latest"
    const val Error = "home:error"
    const val Notice = "home:notice"
    const val Today = "home:today"
    const val Scouts = "home:scouts"
    const val LoadingOne = "home:loading-1"
    const val LoadingTwo = "home:loading-2"
}
