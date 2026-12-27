package neiro.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.screen.SettingsAppearanceScreen
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.core.navigation.LocalBackButtonVisibility
import mihon.core.navigation.LocalNavigator
import neiro.app.IconSheet
import neiro.app.PickedIcon
import neiro.home.HomePreferences
import neiro.home.HomeTabs
import neiro.home.SmallApp
import neiro.home.rememberSmallAppContent
import neiro.look.Look
import neiro.look.LookDraft
import neiro.look.LookPreferences
import neiro.look.LookRow
import neiro.look.ModeRow
import neiro.look.SmallLook
import neiro.look.StoreDraftOnLeave
import neiro.look.ThemeChoices
import neiro.look.ThemeRow
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.isDark
import neiro.look.pickedBlack
import neiro.look.pickedMode
import neiro.look.wholeWindow
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The look, the colours and the icon, in place of Mihon's Appearance, whose other settings are behind its last row. All of
 * the app shows a pick at once: the looks on three small apps of the user's own, the colours everywhere ([LookDraft]).
 */
@Serializable
data object AppearanceScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_appearance

    /** For the search only. */
    @Composable
    override fun getPreferences(): List<Preference> = listOf(
        MR.strings.neiro_look,
        MR.strings.pref_app_theme,
        MR.strings.pref_dark_theme_pure_black,
        MR.strings.neiro_icon,
        MR.strings.pref_category_display,
    ).map { Preference.PreferenceItem.TextPreference(stringResource(it)) }

    @Composable
    override fun Content() {
        StoreDraftOnLeave()
        // From the search; all of it is on one screen
        LaunchedEffect(Unit) { SearchableSettings.highlightKey = null }
        val navigator = LocalNavigator.current
        val back = { navigator.pop() }.takeIf { LocalBackButtonVisibility.current }
        Scaffold(
            topBar = {
                // Nothing goes under it, and with a ground of its own it would follow a change of colours late
                AppBar(
                    title = stringResource(getTitleRes()),
                    navigateUp = back?.let { { val _ = it() } },
                    backgroundColor = Color.Transparent,
                )
            },
        ) { padding -> Page(padding) }
    }
}

@Composable
private fun Page(padding: PaddingValues) {
    val direction = LocalLayoutDirection.current
    val foot = Modifier.padding(bottom = padding.calculateBottomPadding())
    val window = wholeWindow()
    val black = remember { ShownBlack() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(
                start = padding.calculateStartPadding(direction),
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(direction),
            ),
    ) {
        val room = maxHeight - padding.calculateBottomPadding()
        if (window.height < 480.dp && window.width > window.height) {
            // On its side: phones upright, and the choices scroll beside them
            val shown = DpSize(412.dp, 870.dp)
            val half = maxWidth / 2
            Row {
                Column(foot.widthIn(max = half).weight(1f)) {
                    Looks(shown, high = room - 60.dp, black)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).then(foot)) {
                    ThemeChoices()
                    BlackRow(black)
                    IconRow()
                    DisplayRow()
                }
            }
            return@BoxWithConstraints
        }
        val pane = maxWidth
        val high = minOf(maxOf(240.dp, room / 2) - 12.dp, pane * 0.6f * (window.height / window.width))
        Column(Modifier.verticalScroll(rememberScrollState()).then(foot)) {
            Looks(window, high, black)
            if (pane >= 820.dp) {
                ThemeRow()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ModeRow(Modifier.weight(1f))
                    Box(Modifier.weight(1f)) { BlackRow(black) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { IconRow() }
                    Box(Modifier.weight(1f)) { DisplayRow() }
                }
            } else {
                ThemeChoices()
                BlackRow(black)
                IconRow()
                DisplayRow()
            }
        }
    }
}

/** Pure black was just switched on while the app is light: the small apps show it until the next pick. */
@Stable
private class ShownBlack {
    private var at by mutableStateOf<LookDraft?>(null)
    private var on by mutableStateOf<Look?>(null)

    fun show(look: Look) {
        at = LookDraft.current
        on = look
    }

    fun isShown(look: Look): Boolean = at != null && at == LookDraft.current && on == look
}

/** The app in each look, as in the window [shown] and [high], and their names under them. */
@Composable
private fun Looks(shown: DpSize, high: Dp, black: ShownBlack) = BoxWithConstraints {
    val looks = LookPreferences.instance
    val look by looks.look.collectAsState()
    val scope = rememberCoroutineScope()
    val home = HomePreferences.instance
    val saved by home.tabs.collectAsState()
    val tabs = remember(saved) { HomeTabs.parse(saved) }
    val isAtSide by home.tabsAtSide.collectAsState()
    var isHome by rememberSaveable { mutableStateOf(HomeTabs.start(home.opensOn.get(), tabs) != TopLevelRoute.Library) }

    val margin = appLook.margin
    val wide = high * (shown.width / shown.height)
    val reach = with(LocalDensity.current) {
        (wide * 3 + GAP * 2 + margin * 2 - maxWidth).toPx().coerceAtLeast(0f)
    }
    // Rests at the look, also in another window
    val scroll = remember(reach) { ScrollState((reach * look.ordinal / 2).roundToInt()) }
    fun place() = if (scroll.maxValue in 1..<Int.MAX_VALUE) scroll.value * 2f / scroll.maxValue else null
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress }.dropWhile { !it }.collect { isMoving ->
            if (!isMoving) place()?.let { looks.pick(Look.entries[it.roundToInt()]) }
        }
    }
    val go = { to: Look ->
        if (scroll.maxValue > 0) {
            val _ = scope.launch { scroll.animateScrollTo(scroll.maxValue * to.ordinal / 2) }
        } else {
            looks.pick(to)
        }
    }
    val isDark = LookDraft.current.isDark() || black.isShown(look)
    // Not while the page is on its way in: they are drawn once it stands
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var isStanding by remember { mutableStateOf(false) }
    LaunchedEffect(state) { if (state == Lifecycle.State.RESUMED) isStanding = true }
    val content = if (isStanding) rememberSmallAppContent() else null
    val seen by animateFloatAsState(if (content == null) 0f else 1f, tween(150), label = "small")
    val page = if (isHome) HomeRoute else TopLevelRoute.Library

    Column {
        Row(
            Modifier
                .fillMaxWidth()
                // The words say it
                .clearAndSetSemantics {}
                .horizontalScroll(scroll, flingBehavior = rememberSnapFlingBehavior(remember(scroll) { Stops(scroll) }))
                .padding(horizontal = margin),
            Arrangement.spacedBy(GAP, Alignment.CenterHorizontally),
        ) {
            Look.entries.forEach { entry ->
                val tap = Modifier.clickable(interactionSource = null, indication = null) {
                    if (entry == look) isHome = !isHome else go(entry)
                }
                SmallLook(entry, entry == look, Modifier.size(wide, high), isDark) {
                    if (content != null) {
                        Box(Modifier.graphicsLayer { alpha = seen }) {
                            SmallApp(content, page, tabs, isAtSide, shown.width)
                        }
                    }
                    // Over it: nothing in there is to be touched
                    Box(Modifier.fillMaxSize().then(tap))
                }
            }
        }
        LookRow(Modifier.padding(top = 12.dp), { place() ?: look.ordinal.toFloat() }, go)
    }
}

/** A fling ends with the first look at the start, the last at the end, or the one between in the middle. */
private class Stops(private val scroll: ScrollState) : SnapLayoutInfoProvider {
    override fun calculateSnapOffset(velocity: Float): Float {
        val stops = List(Look.entries.size) { scroll.maxValue * it / 2f - scroll.value }
        val onward = when {
            velocity > FLUNG -> stops.firstOrNull { it > 0 }
            velocity < -FLUNG -> stops.lastOrNull { it < 0 }
            else -> null
        }
        return onward ?: stops.minBy { abs(it) }
    }

    private companion object {
        /** Pixels a second. */
        const val FLUNG = 400f
    }
}

@Composable
private fun BlackRow(shown: ShownBlack) {
    val look by LookPreferences.instance.look.collectAsState()
    val isBlack = pickedBlack()
    val isDark = LookDraft.current.isDark()
    SwitchPreferenceWidget(
        title = stringResource(MR.strings.pref_dark_theme_pure_black),
        checked = isBlack,
        enabled = pickedMode() != ThemeMode.LIGHT,
        onCheckedChanged = { picked ->
            LookDraft.change { it.copy(isBlack = picked) }
            if (picked && !isDark) shown.show(look)
        },
    )
}

@Composable
private fun IconRow() {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    if (isOpen) IconSheet { isOpen = false }
    TextPreferenceWidget(
        title = stringResource(MR.strings.neiro_icon),
        widget = { PickedIcon() },
        onPreferenceClick = { isOpen = true },
    )
}

@Composable
private fun DisplayRow() {
    val navigator = LocalNavigator.current
    TextPreferenceWidget(
        title = stringResource(MR.strings.pref_category_display),
        // What it's looked for by, not all there is
        subtitle = listOf(
            MR.strings.pref_app_language,
            MR.strings.pref_tablet_ui_mode,
            MR.strings.pref_date_format,
            MR.strings.pref_time_format,
        ).map { stringResource(it) }.dotted(),
        onPreferenceClick = { navigator.push(SettingsAppearanceScreen) },
    )
}

private val GAP = 14.dp
