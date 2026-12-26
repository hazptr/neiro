package neiro.setup

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.isDynamicColorAvailable
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.Navigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import neiro.chapters.ScrollingChipRow
import neiro.chapters.SheetChip
import neiro.home.HomeLayout
import neiro.home.HomePreferences
import neiro.home.HomeTabs
import neiro.home.HomeUiGraph
import neiro.home.SmallApp
import neiro.home.SmallAppContent
import neiro.look.GivenLook
import neiro.look.Look
import neiro.look.LookEasing
import neiro.look.LookPreferences
import neiro.look.MainButton
import neiro.look.Widths
import neiro.look.appLook
import neiro.look.isOwnTheme
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookSheetShape
import neiro.look.title
import neiro.look.windowWidth
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** What an update has the choice of first. */
internal enum class Way(val look: Look, val layout: HomeLayout) {
    BEFORE(Look.MATERIAL, HomeLayout.LIBRARY_FIRST),
    LINE(Look.LINE, HomeLayout.HOME_FIRST),
    CUT(Look.CUT, HomeLayout.HOME_FIRST),
    MATERIAL(Look.MATERIAL, HomeLayout.HOME_FIRST),
    ;

    val title: StringResource get() = if (this == BEFORE) MR.strings.neiro_setup_before else look.title

    companion object {
        /** The one the app is in; a look keeps being it when only its layout was changed. */
        fun of(look: Look, layout: HomeLayout): Way =
            entries.firstOrNull { it.look == look && it.layout == layout } ?: entries.first { it.look == look }

        /** The one the app is in is left as it is. */
        fun pick(way: Way, looks: LookPreferences, home: HomePreferences) {
            if (way == of(looks.look.get(), home.layout)) return
            looks.pick(way.look)
            home.layout = way.layout
        }
    }
}

/**
 * The [app], and while [isOn] what an update asks: the four [Way]s side by side, then in the one tapped the layout and
 * the library's display. Everything is set as it's tapped, so leaving loses nothing, and Start is only the way out.
 */
@Composable
internal fun SetupWays(isOn: Boolean, tabNavigator: Navigator, app: @Composable () -> Unit) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val growth = remember { Growth() }
    Column(Modifier.fillMaxSize().background(lookColors.bg)) {
        val clearOfFoot = Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
        Box(Modifier.weight(1f).then(if (isOn) clearOfFoot else Modifier).onPlaced { growth.place = it }) {
            if (!isOn || isOpen) {
                if (isOn) BackHandler { isOpen = false }
                Box(Modifier.growing(growth)) { app() }
            } else {
                Ways { from ->
                    showStart(context, tabNavigator)
                    scope.launch {
                        growth.start(from)
                        isOpen = true
                        growth.run()
                    }
                }
            }
        }
        AnimatedVisibility(isOn, enter = EnterTransition.None) {
            Foot(isOpen, tabNavigator, onBack = { isOpen = false }) {
                if (!isOpen) showStart(context, tabNavigator)
                Setup.instance.finish()
            }
        }
    }
}

/** Where the app opens; without anything on Home that's the library. */
private fun showStart(context: Context, tabNavigator: Navigator) {
    val home = HomePreferences.instance
    val start = HomeTabs.start(home.opensOn.get(), HomeTabs.parse(home.tabs.get()))
    val isEmpty = start == HomeRoute && homeData(context).content.value?.reading?.isEmpty() == true
    tabNavigator.restart(if (isEmpty) TopLevelRoute.Library else start)
}

@Composable
private fun Ways(onOpen: (Rect) -> Unit) {
    val context = LocalContext.current
    val home by homeData(context).content.collectAsStateWithLifecycle()
    val model = metroViewModel<LibraryViewModel>()
    val library by model.state.collectAsStateWithLifecycle()
    val content = home?.takeUnless { library.isLoading }?.let { SmallAppContent(it.reading, library, model) }
    val isThere = content != null
    LaunchedEffect(isThere) { if (isThere) (context as? MainActivity)?.ready = true }
    BoxWithConstraints(
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        ),
    ) {
        val isLow = maxHeight < 380.dp
        val margin = if (maxWidth >= Widths.WIDE) 32.dp else 16.dp
        Column {
            appLook.title(
                stringResource(MR.strings.neiro_setup_pick),
                Modifier.padding(horizontal = margin, vertical = if (isLow) 4.dp else 12.dp),
                onOneLine = true,
            )
            Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
                Way.entries.chunked(if (isLow) 4 else 2).forEach { row ->
                    Row(
                        Modifier.weight(1f).padding(horizontal = margin),
                        Arrangement.spacedBy(if (margin > 16.dp) 24.dp else 14.dp),
                    ) {
                        // On a low screen as a phone upright
                        row.forEach {
                            WayTile(it, content, if (isLow) 400.dp else windowWidth(), Modifier.weight(1f), onOpen)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WayTile(way: Way, content: SmallAppContent?, width: Dp, modifier: Modifier, onOpen: (Rect) -> Unit) {
    val looks = LookPreferences.instance
    val home = HomePreferences.instance
    val look by looks.look.collectAsState()
    // Read again with the tabs
    val tabs by home.tabs.collectAsState()
    val layout = remember(tabs) { home.layout }
    val isPicked = Way.of(look, layout) == way
    val ring = if (isPicked) lookColors.accent else lookColors.rule
    val title = stringResource(way.title)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val theme by uiPreferences().appTheme.collectAsState()
    Box(modifier) {
        Column(Modifier.clearAndSetSemantics {}) {
            GivenLook(way.look, theme, isOwnTheme(theme)) {
                val shape = lookCoverShape(RoundedCornerShape(14.dp))
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onPlaced { place[0] = it }
                        .clip(shape)
                        .background(lookColors.bg)
                        .border(if (isPicked) 3.dp else 1.dp, ring, shape),
                ) {
                    val inRing = Modifier.fillMaxSize().padding(if (isPicked) 3.dp else 1.dp)
                    if (content != null) SmallApp(content, if (isPicked) layout else way.layout, width, inRing)
                }
            }
            Text(
                title,
                Modifier.padding(vertical = 4.dp),
                lookColors.ink,
                style = MaterialTheme.typography.titleMedium,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
            )
        }
        // Over it: nothing in there is to be touched
        Spacer(
            Modifier
                .matchParentSize()
                .selectable(isPicked, role = Role.RadioButton) {
                    Way.pick(way, looks, home)
                    onOpen(place[0]?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero)
                }
                .semantics { contentDescription = title },
        )
    }
}

/** What is asked at the step shown, with Start always in the same spot. */
@Composable
private fun Foot(isOpen: Boolean, tabNavigator: Navigator, onBack: () -> Unit, onStart: () -> Unit) {
    val need = currentNeeds().firstOrNull {
        // The app says the ones under way itself
        it !is Need.Restoring && it !is Need.Updating && it !is Need.LoggedOut && !(isOpen && it.isNow)
    }
    val choices: @Composable () -> Unit = {
        Column {
            if (need != null) NeedLine(need)
            if (isOpen) AppChoices(tabNavigator) else ColorChoices()
        }
    }
    val go: @Composable () -> Unit = {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isOpen) {
                IconButton(onBack) {
                    Icon(
                        MaterialSymbols.AutoMirroredRounded.ArrowBack,
                        stringResource(MR.strings.action_bar_up_description),
                    )
                }
            }
            val label = stringResource(MR.strings.neiro_setup_start)
            appLook.mainButton(
                MainButton(label, null, label, lookColors.accent, lookColors.onAccent, onStart),
                Modifier.weight(1f),
            )
        }
    }
    Surface(
        color = lerp(lookColors.bg, lookColors.ink, 0.09f),
        shape = lookSheetShape(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
    ) {
        val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
        BoxWithConstraints(Modifier.windowInsetsPadding(sides).padding(top = 8.dp)) {
            if (maxWidth >= Widths.WIDE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { choices() }
                    Box(Modifier.weight(1f)) { go() }
                }
            } else {
                Column {
                    choices()
                    go()
                }
            }
        }
    }
}

@Composable
private fun AppChoices(tabNavigator: Navigator) {
    val context = LocalContext.current
    val home = HomePreferences.instance
    val tabs by home.tabs.collectAsState()
    val layout = remember(tabs) { home.layout }
    val display = context.appGraph.libraryPreferences.displayMode
    val shown by display.collectAsState()
    Choices(MR.strings.neiro_setup_layout) {
        HomeLayout.entries.forEach {
            SheetChip(stringResource(it.title), it == layout, Role.RadioButton, onClick = {
                if (it != layout) home.layout = it
                showStart(context, tabNavigator)
            })
        }
    }
    Choices(MR.strings.action_display_mode) {
        DISPLAYS.forEach { (mode, title) ->
            SheetChip(stringResource(title), mode == shown, Role.RadioButton, onClick = {
                display.set(mode)
                tabNavigator.replaceAll(TopLevelRoute.Library)
            })
        }
    }
}

@Composable
private fun ColorChoices() {
    val look by LookPreferences.instance.look.collectAsState()
    val mode = uiPreferences().themeMode
    val shown by mode.collectAsState()
    val theme by uiPreferences().appTheme.collectAsState()
    val picked = if (look != Look.MATERIAL && isOwnTheme(theme)) AppTheme.DEFAULT else theme
    // Theirs stays where it is as others are tried
    val theirs = rememberSaveable { picked }
    Choices(MR.strings.pref_app_theme) {
        MODES.forEach { (entry, title) ->
            SheetChip(stringResource(title), entry == shown, Role.RadioButton, onClick = { mode.set(entry) })
        }
        val themes = AppTheme.entries.filter {
            it.titleRes != null && (it != AppTheme.MONET || DeviceUtil.isDynamicColorAvailable)
        }
        themes.sortedByDescending {
            if (it == AppTheme.DEFAULT) {
                2
            } else if (it == theirs) {
                1
            } else {
                0
            }
        }.forEach {
            Swatch(it, look, it == picked)
        }
    }
}

/** The ground and the accent of [theme] in this [look]. */
@Composable
private fun Swatch(theme: AppTheme, look: Look, isPicked: Boolean) {
    val preference = uiPreferences().appTheme
    val name = stringResource(theme.titleRes!!)
    val ring = if (isPicked) lookColors.ink else lookColors.rule
    val shape = lookCoverShape(CircleShape)
    GivenLook(look, theme, isOwn = theme == AppTheme.DEFAULT) {
        val colors = lookColors
        Spacer(
            Modifier
                .size(48.dp)
                .clip(shape)
                .selectable(isPicked, role = Role.RadioButton) { preference.set(theme) }
                .semantics { contentDescription = name }
                .padding(6.dp)
                .border(if (isPicked) 3.dp else 1.dp, ring, shape)
                .padding(if (isPicked) 6.dp else 4.dp)
                .clip(shape)
                .drawBehind {
                    drawRect(colors.bg)
                    val accent = Path().apply {
                        lineTo(size.width * 0.75f, 0f)
                        lineTo(size.width * 0.25f, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(accent, colors.accent)
                },
        )
    }
}

@Composable
private fun Choices(label: StringResource, content: @Composable () -> Unit) {
    val said = stringResource(label)
    ScrollingChipRow(Modifier.selectableGroup().semantics { contentDescription = said }, appLook.margin, content)
}

/** The app coming out of the place its small one had. */
private class Growth {
    val part = Animatable(1f)

    /** Of what grows, in the window. */
    var place: LayoutCoordinates? = null
    var from = Rect.Zero

    suspend fun start(rect: Rect) {
        val at = place?.takeIf { it.isAttached }?.boundsInRoot() ?: return
        if (rect.isEmpty) return
        from = rect.translate(-at.left, -at.top)
        part.snapTo(0f)
    }

    suspend fun run() {
        val _ = part.animateTo(1f, tween(320, easing = LookEasing))
    }
}

private fun Modifier.growing(growth: Growth): Modifier = graphicsLayer {
    val part = growth.part.value
    if (part == 1f) return@graphicsLayer
    val from = growth.from
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = lerp(from.width / size.width, 1f, part)
    scaleY = scaleX
    translationX = from.left * (1 - part)
    translationY = from.top * (1 - part)
}

private fun homeData(context: Context) = context.metroGraph<HomeUiGraph>().homeData

@Composable
private fun uiPreferences(): UiPreferences = LocalContext.current.appGraph.uiPreferences

private val MODES = listOf(
    ThemeMode.SYSTEM to MR.strings.theme_system,
    ThemeMode.LIGHT to MR.strings.theme_light,
    ThemeMode.DARK to MR.strings.theme_dark,
)

private val DISPLAYS = listOf(
    LibraryDisplayMode.CompactGrid to MR.strings.action_display_grid,
    LibraryDisplayMode.ComfortableGrid to MR.strings.action_display_comfortable_grid,
    LibraryDisplayMode.CoverOnlyGrid to MR.strings.action_display_cover_only_grid,
    LibraryDisplayMode.List to MR.strings.action_display_list,
)
