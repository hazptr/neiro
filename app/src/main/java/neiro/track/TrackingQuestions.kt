package neiro.track

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import dev.icerock.moko.resources.PluralsResource
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import neiro.look.LocalCoversFly
import neiro.look.Word
import neiro.look.appLook
import neiro.look.isLow
import neiro.look.isWide
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.pageMotion
import neiro.look.titleSize
import neiro.setup.SecondButton
import neiro.setup.SetupFrame
import neiro.setup.StartButton
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** What there is to ask about tracking ([TrackingAnswers.open]), one question at a time. */
@Serializable
data object TrackingQuestionsRoute : NavKey

/** The question whether the library is tracked, asked again for the trackers it isn't tracked on. */
@Serializable
data object TrackAutomaticallyRoute : NavKey

/** One of the two questions, and what its words need. */
internal sealed interface TrackingQuestion {

    data object MangaBaka : TrackingQuestion

    /**
     * [names] are the new trackers, [found] the series that would follow, null until they are known. [goesOn]: others will
     * as they are read.
     */
    data class Library(val names: List<String>, val goesOn: Boolean, val found: AutoTracking.Found? = null) :
        TrackingQuestion {
        /** What says how many they are. */
        val counted: PluralsResource
            get() = if (goesOn) MR.plurals.neiro_tracking_linked_more else MR.plurals.neiro_tracking_linked_count
    }
}

/** Goes through what is [asked], what is open when it is made. Closed with the app, the rest stays open. */
internal class TrackingQuestionsModel(
    private val auto: AutoTracking,
    private val scan: LibraryScan,
    private val answers: TrackingAnswers,
    private val logins: Logins,
    private val asked: TrackingAnswers.Questions = answers.openNow(),
) : ViewModel() {
    private var counting: Job? = null
    private var isOver = false

    private val mutableQuestion = MutableStateFlow(
        when {
            asked.asksMangaBaka -> TrackingQuestion.MangaBaka
            asked.trackers.isNotEmpty() -> library()
            else -> null
        },
    )

    /** Null when there was nothing to ask, or he picked series himself instead. The last one stays. */
    val question: StateFlow<TrackingQuestion?> = mutableQuestion.asStateFlow()

    init {
        if (question.value is TrackingQuestion.Library) count()
        viewModelScope.launch {
            answers.chosen.drop(1).collect {
                isOver = true
                mutableQuestion.value = null
            }
        }
    }

    /** Returns whether that was the last question. */
    fun answer(isYes: Boolean): Boolean {
        if (isOver) return false
        when (question.value) {
            TrackingQuestion.MangaBaka -> {
                scan.matchWithMangaBaka(isYes)
                if (asked.trackers.isEmpty()) {
                    isOver = true
                } else {
                    mutableQuestion.value = library()
                    count()
                }
            }

            is TrackingQuestion.Library -> {
                scan.trackLibrary(asked.trackers, isYes)
                // Ask first, whatever the switch said before
                if (!isYes) answers.asksToTrack.set(true)
                isOver = true
            }

            null -> isOver = true
        }
        return isOver
    }

    /** To the question before; from the first one it leaves, with a no to what isn't answered. Returns whether it left. */
    fun back(): Boolean {
        if (isOver) return false
        if (asked.asksMangaBaka && question.value is TrackingQuestion.Library) {
            counting?.cancel()
            mutableQuestion.value = TrackingQuestion.MangaBaka
            return false
        }
        isOver = true
        val left = answers.openNow()
        if (left.asksMangaBaka) scan.matchWithMangaBaka(false)
        if (left.trackers.isNotEmpty()) scan.trackLibrary(left.trackers, false)
        return true
    }

    /** For the question on show: before it is, the number would have nowhere to go. */
    private fun count() {
        counting?.cancel()
        counting = viewModelScope.launch {
            val found = withContext(Dispatchers.Default) { auto.countLibrary(asked.trackers) }
            mutableQuestion.update { if (it is TrackingQuestion.Library) it.copy(found = found) else it }
        }
    }

    private fun library() = TrackingQuestion.Library(
        names = logins.own().filter { it.id in asked.trackers }.map { it.name },
        goesOn = auto.followsReading,
    )
}

/** What is open, or [isAgain] as [TrackAutomaticallyRoute] says. */
@Composable
internal fun TrackingQuestionsScreen(isAgain: Boolean = false) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val model = viewModel {
        context.metroGraph<AutoTrackingGraph>().run {
            val asked = trackingAnswers.run { if (isAgain) notTracked() else openNow() }
            TrackingQuestionsModel(autoTracking, libraryScan, trackingAnswers, logins, asked)
        }
    }
    val question by model.question.collectAsStateWithLifecycle()
    LaunchedEffect(question == null) { if (question == null) navigator.pop() }
    BackHandler { if (model.back()) navigator.pop() }
    val choose = trackDoor(isAnswer = true)
    question?.let {
        TrackingQuestionPage(it, onChoose = {
            choose?.invoke(TrackScope.Library)
        }) { isYes -> if (model.answer(isYes)) navigator.pop() }
    }
}

/** One [question] on setup's page. [onChoose]: the user picks the series of his library himself. */
@Composable
internal fun TrackingQuestionPage(
    question: TrackingQuestion,
    onChoose: () -> Unit = {},
    onAnswer: (isYes: Boolean) -> Unit,
) {
    val title = titleOf(question)
    val pages = pageMotion()
    // The answers are in the same place each time: a second tap isn't one to the question that just came
    val since = remember(question::class) { SystemClock.uptimeMillis() }
    val twice = LocalViewConfiguration.current.doubleTapTimeoutMillis
    fun answer(isYes: Boolean) {
        if (SystemClock.uptimeMillis() - since >= twice) onAnswer(isYes)
    }
    SetupFrame(
        // Upright, the drawing gets all that the words leave: a wide window has no other use for it
        most = if (isWide()) 1f else 0.52f,
        done = 1f,
        modifier = Modifier.semantics { paneTitle = title },
        rest = {
            AnimatedContent(
                targetState = question,
                transitionSpec = { pages.step(isNext = targetState is TrackingQuestion.Library) },
                contentKey = { it::class },
                label = "question",
            ) { Words(it, onChoose) }
        },
        foot = {
            StartButton(stringResource(MR.strings.neiro_tracking_yes)) { answer(true) }
            val no = when (question) {
                TrackingQuestion.MangaBaka -> MR.strings.action_not_now
                is TrackingQuestion.Library -> MR.strings.neiro_tracking_ask_first
            }
            SecondButton(stringResource(no)) { answer(false) }
        },
    )
}

@Composable
private fun Words(question: TrackingQuestion, onChoose: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    val sides = Modifier.padding(horizontal = appLook.margin)
    if (question == TrackingQuestion.MangaBaka) MangaBakaFace(56.dp, sides.padding(top = 20.dp))
    Title(titleOf(question), sides.padding(top = 12.dp))
    Box(sides.padding(top = 4.dp)) {
        when (question) {
            TrackingQuestion.MangaBaka -> Line(stringResource(MR.strings.neiro_tracking_match_about))

            is TrackingQuestion.Library -> {
                val count = question.found?.count ?: 0
                val some = if (count > 0) count else 10
                // As high from the start as with a number, which may take a second line
                Line(pluralStringResource(question.counted, some, some), Modifier.alpha(0f).clearAndSetSemantics {})
                Line(
                    if (count == 0) {
                        stringResource(MR.strings.neiro_tracking_linked)
                    } else {
                        pluralStringResource(question.counted, count, count)
                    },
                )
            }
        }
    }
    if (question is TrackingQuestion.Library) {
        Covers(question.found?.first.orEmpty(), sides.padding(top = 16.dp))
        Word(
            text = stringResource(MR.strings.neiro_tracking_choose) + " ›",
            onClick = onChoose,
            modifier = Modifier.padding(horizontal = appLook.margin - 12.dp),
            color = lookColors.accent,
        )
    }
}

@Composable
private fun Line(text: String, modifier: Modifier = Modifier) = Text(
    text = text,
    modifier = modifier,
    color = lookColors.ink,
    style = appLook.fitted(MaterialTheme.typography.bodyLarge, text).copy(lineBreak = LineBreak.Heading),
)

/** The first of [series], as many as fit on one line; a single one with its title. Their room is there before they are. */
@Composable
private fun Covers(series: List<Manga>, modifier: Modifier) {
    val width = if (isWide() && !isLow()) 96.dp else 72.dp
    val shown by animateFloatAsState(if (series.isEmpty()) 0f else 1f, lookMotion.swap, label = "covers")
    BoxWithConstraints(modifier.fillMaxWidth().height(width * 1.5f)) {
        val fitting = series.take(fitting(maxWidth, width, COVER_GAP))
        if (fitting.isEmpty()) return@BoxWithConstraints
        val titles = fitting.joinToString { it.title }
        Row(
            Modifier.graphicsLayer { alpha = shown }.clearAndSetSemantics { contentDescription = titles },
            horizontalArrangement = Arrangement.spacedBy(COVER_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalCoversFly provides false) {
                fitting.forEach { appLook.cover(it.asMangaCover(), it.title, Modifier.size(width, width * 1.5f)) }
            }
            val only = series.singleOrNull() ?: return@Row
            Text(
                text = only.title,
                modifier = Modifier.padding(start = 16.dp - COVER_GAP),
                color = lookColors.ink,
                style = appLook.fitted(MaterialTheme.typography.titleMedium, only.title),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** How many that are [each] so wide fit whole in [room], with [gap] between them. */
internal fun fitting(room: Dp, each: Dp, gap: Dp): Int = ((room + gap) / (each + gap)).toInt()

/** As the look writes a page's title, but in lines of a length, and whole in large letters too. */
@Composable
private fun Title(text: String, modifier: Modifier) {
    val style = appLook.headerTitle(text).style
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = style.copy(lineBreak = LineBreak.Heading),
        autoSize = titleSize(style),
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun titleOf(question: TrackingQuestion): String = when (question) {
    TrackingQuestion.MangaBaka -> stringResource(MR.strings.neiro_tracking_match_ask)

    is TrackingQuestion.Library ->
        stringResource(MR.strings.neiro_tracking_library_ask, question.names.joinToString())
}

/** MangaBaka's picture. Words with its name are always beside it, and say it to TalkBack. */
@Composable
internal fun MangaBakaFace(size: Dp, modifier: Modifier = Modifier) =
    Image(painterResource(R.drawable.brand_mangabaka), contentDescription = null, modifier.size(size))

private val COVER_GAP = 8.dp
