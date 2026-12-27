package neiro.setup

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.ui.main.MainActivity
import kotlinx.coroutines.delay
import neiro.home.ClockVeil
import neiro.home.OpensOn
import neiro.home.PictureAndRest
import neiro.look.LookDraft
import neiro.look.LookRow
import neiro.look.MainButton
import neiro.look.PictureEdge
import neiro.look.PlaceWord
import neiro.look.PlaceWords
import neiro.look.ThemeChoices
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.rememberLookChange
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/**
 * The first screen, which stands as Home does, and all of setup: the way in, a backup's restore, and with a library
 * what there is to choose about it, of the [places] too which one the app opens on. [onStart] gets whether there is a
 * library.
 */
@Composable
internal fun SetupFirst(
    places: List<OpensOn>,
    opensOn: OpensOn,
    onOpensOn: (OpensOn) -> Unit,
    listsInBar: Boolean,
    onListsInBar: (Boolean) -> Unit,
    onStart: (withSeries: Boolean) -> Unit,
    /** Null until it's known. */
    library: SetupLibrary? = remember { Setup.instance }.library.collectAsStateWithLifecycle().value,
) {
    val context = LocalContext.current
    val setup = remember { Setup.instance }
    if (library == null) return
    LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }
    val restore = remember { Restore.instance }
    val restoring = seenFor(library.isRestoring)
    val hasSeries = !library.isEmpty && !restoring
    val needs = currentNeeds()
        .filter {
            it !is Need.Restoring && it !is Need.Updating && it !is Need.LoggedOut && it !is Need.OldMusic
        }
    val pick = rememberRestorePicker()
    val notificationsFirst = rememberNotificationsFirst()
    val changeLook = rememberLookChange()
    val look = appLook
    Scaffold { padding ->
        val scroll = rememberScrollState()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val edge = if (maxWidth >= 600.dp && maxWidth > maxHeight) PictureEdge.END else PictureEdge.FOOT
            PictureAndRest(
                edge = edge,
                height = maxHeight - padding.calculateBottomPadding(),
                most = 0.52f,
                under = null,
                top = padding.calculateTopPadding(),
                modifier = Modifier
                    .verticalScroll(scroll)
                    .padding(PaddingValues(bottom = padding.calculateBottomPadding())),
                picture = {
                    Crossfade(
                        targetState = restoring || hasSeries,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(look.pictureEdge(edge, 0f, lookColors.accent))
                            // The words under it say it to TalkBack
                            .clearAndSetSemantics {}
                            .clickable(interactionSource = null, indication = null) { changeLook(null) },
                        animationSpec = tween(500),
                        label = "setupPicture",
                    ) { withCovers ->
                        if (withCovers) {
                            CoverWall(setup.covers, filling = restoring, Modifier.fillMaxSize())
                        } else {
                            SetupPage(Modifier.fillMaxSize())
                        }
                    }
                },
            ) {
                AnimatedContent(
                    targetState = restoring,
                    transitionSpec = { fadeIn(tween(200, delayMillis = 100)) togetherWith fadeOut(tween(100)) },
                    label = "setupTitle",
                ) { isRestoring ->
                    if (isRestoring) {
                        RestoreProgress(restore)
                    } else {
                        look.title(
                            stringResource(MR.strings.app_name),
                            Modifier.padding(start = look.margin, end = look.margin, top = 12.dp),
                            onOneLine = false,
                        )
                    }
                }
                AnimatedVisibility(!restoring && needs.isNotEmpty()) {
                    Column(Modifier.padding(top = 4.dp)) { needs.forEach { NeedLine(it) } }
                }
                LookRow(Modifier.padding(top = 8.dp))
                // The backup's win
                AnimatedVisibility(!restoring) { ThemeChoices() }
                AnimatedVisibility(hasSeries) {
                    Column {
                        Choice(
                            label = stringResource(MR.strings.neiro_opens_on),
                            words = places.map { place ->
                                PlaceWord(stringResource(place.title)) { onOpensOn(place) }
                            },
                            selected = places.indexOf(opensOn).coerceAtLeast(0),
                        )
                        Choice(
                            label = stringResource(MR.strings.neiro_setup_lists),
                            words = listOf(
                                PlaceWord(stringResource(MR.strings.neiro_setup_lists_home)) { onListsInBar(false) },
                                PlaceWord(stringResource(MR.strings.neiro_setup_lists_bar)) { onListsInBar(true) },
                            ),
                            selected = if (listsInBar) 1 else 0,
                        )
                    }
                }
                AnimatedVisibility(!restoring) {
                    look.mainButton(
                        MainButton(
                            label = stringResource(MR.strings.neiro_setup_start),
                            number = null,
                            together = stringResource(MR.strings.neiro_setup_start),
                            container = lookColors.accent,
                            content = lookColors.onAccent,
                            onClick = {
                                notificationsFirst {
                                    LookDraft.store()
                                    onStart(hasSeries)
                                }
                            },
                        ),
                        Modifier.padding(top = 16.dp, bottom = 8.dp),
                    )
                }
                AnimatedVisibility(!hasSeries) {
                    TextButton(
                        onClick = {
                            if (restoring) {
                                restore.cancel()
                            } else {
                                notificationsFirst {
                                    LookDraft.store()
                                    pick()
                                }
                            }
                        },
                        modifier = Modifier.padding(start = look.margin - 12.dp).heightIn(min = 48.dp),
                    ) {
                        Text(
                            stringResource(if (restoring) MR.strings.action_cancel else MR.strings.pref_restore_backup),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
            ClockVeil(padding.calculateTopPadding(), lookColors.bg, { scroll.value.toFloat() }) { Float.MAX_VALUE }
        }
    }
}

/** [now], but true for a moment at least: a small backup is restored before anyone could see it. */
@Composable
private fun seenFor(now: Boolean): Boolean {
    var shown by remember { mutableStateOf(now) }
    LaunchedEffect(now) {
        if (!now && shown) delay(2.seconds)
        shown = now
    }
    return shown || now
}

/** How far the [restore] is. It goes on in steps of many series, so what is shown catches up with it. */
@Composable
private fun RestoreProgress(restore: Restore) {
    val done by restore.share.collectAsStateWithLifecycle()
    val share by animateFloatAsState(done, tween(1_200), label = "restore")
    val label = stringResource(MR.strings.restoring_backup)
    Column(
        Modifier
            .padding(start = appLook.margin, end = appLook.margin, top = 12.dp)
            // Not every percent
            .clearAndSetSemantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = label
            },
    ) {
        appLook.title(
            stringResource(MR.strings.neiro_restore_running, (share * 100).roundToInt()),
            Modifier,
            onOneLine = false,
        )
        appLook.progress(share, Modifier.fillMaxWidth().padding(vertical = 12.dp))
    }
}

@Composable
private fun Choice(label: String, words: List<PlaceWord>, selected: Int) {
    Column {
        Text(
            text = label,
            modifier = Modifier.padding(start = appLook.margin, top = 8.dp),
            color = lookColors.mid,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
        PlaceWords(
            words = words,
            selected = selected,
            place = { selected.toFloat() },
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}
