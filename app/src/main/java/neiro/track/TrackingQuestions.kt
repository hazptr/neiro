package neiro.track

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.pageMotion
import neiro.look.titleSize
import neiro.setup.SecondButton
import neiro.setup.SetupFrame
import neiro.setup.StartButton
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** What there is to ask about tracking ([TrackingAnswers.open]), one question at a time. */
@Serializable
data object TrackingQuestionsRoute : NavKey

/** One of the two questions, and what its words need. */
internal sealed interface TrackingQuestion {

    /** [names] are all the trackers the user is logged in to. */
    data class MangaBaka(val names: List<String>) : TrackingQuestion

    /**
     * [names] are the new trackers, [isMore] that the library is on others already. [count] is how many series would
     * follow, null until it is known; [isMatching] that MangaBaka helps to find them.
     */
    data class Library(
        val names: List<String>,
        val isMore: Boolean,
        val isMatching: Boolean,
        val count: Int?,
    ) : TrackingQuestion
}

/** Goes through what is open when it is made. Closed with the app, the rest stays open. */
internal class TrackingQuestionsModel(
    private val auto: AutoTracking,
    private val answers: TrackingAnswers,
) : ViewModel() {
    private val asked = answers.openNow()
    private var counting: Job? = null
    private var isOver = false

    private val mutableQuestion = MutableStateFlow(
        when {
            asked.asksMangaBaka -> mangaBaka()
            asked.trackers.isNotEmpty() -> library()
            else -> null
        },
    )

    /** Null when there was nothing to ask. The last one stays. */
    val question: StateFlow<TrackingQuestion?> = mutableQuestion.asStateFlow()

    init {
        if (question.value is TrackingQuestion.Library) count()
    }

    /** Returns whether that was the last question. */
    fun answer(isYes: Boolean): Boolean {
        if (isOver) return false
        when (question.value) {
            is TrackingQuestion.MangaBaka -> {
                auto.matchWithMangaBaka(isYes)
                if (asked.trackers.isEmpty()) {
                    isOver = true
                } else {
                    mutableQuestion.value = library()
                    count()
                }
            }
            is TrackingQuestion.Library -> {
                auto.trackLibrary(asked.trackers, isYes)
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
            mutableQuestion.value = mangaBaka()
            return false
        }
        isOver = true
        val left = answers.openNow()
        if (left.asksMangaBaka) auto.matchWithMangaBaka(false)
        if (left.trackers.isNotEmpty()) auto.trackLibrary(left.trackers, false)
        return true
    }

    private fun mangaBaka() = TrackingQuestion.MangaBaka(answers.ownTrackers().map { it.name })

    /** For the question on show: before it is, the number would have nowhere to go. */
    private fun count() {
        counting?.cancel()
        counting = viewModelScope.launch {
            val count = withContext(Dispatchers.Default) { auto.countLibrary(asked.trackers) }
            mutableQuestion.update { if (it is TrackingQuestion.Library) it.copy(count = count) else it }
        }
    }

    private fun library(): TrackingQuestion.Library {
        val (new, others) = answers.ownTrackers().partition { it.id in asked.trackers }
        val trackedOn = answers.trackedOn()
        return TrackingQuestion.Library(
            names = new.map { it.name },
            isMore = others.any { it.id in trackedOn },
            isMatching = answers.matchesWithMangaBaka(),
            count = null,
        )
    }
}

@Composable
internal fun TrackingQuestionsScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val model = viewModel {
        context.metroGraph<AutoTrackingGraph>().run { TrackingQuestionsModel(autoTracking, trackingAnswers) }
    }
    val question by model.question.collectAsStateWithLifecycle()
    LaunchedEffect(question == null) { if (question == null) navigator.pop() }
    BackHandler { if (model.back()) navigator.pop() }
    question?.let {
        TrackingQuestionPage(it) { isYes -> if (model.answer(isYes)) navigator.pop() }
    }
}

/** One [question] on setup's page. */
@Composable
internal fun TrackingQuestionPage(question: TrackingQuestion, onAnswer: (isYes: Boolean) -> Unit) {
    val title = titleOf(question)
    val pages = pageMotion()
    // The answers are in the same place each time: a second tap isn't one to the question that just came
    val since = remember(question::class) { SystemClock.uptimeMillis() }
    val twice = LocalViewConfiguration.current.doubleTapTimeoutMillis
    fun answer(isYes: Boolean) {
        if (SystemClock.uptimeMillis() - since >= twice) onAnswer(isYes)
    }
    SetupFrame(
        most = 0.52f,
        done = 1f,
        modifier = Modifier.semantics { paneTitle = title },
        rest = {
            AnimatedContent(
                targetState = question,
                transitionSpec = { pages.step(isNext = targetState is TrackingQuestion.Library) },
                contentKey = { it::class },
                label = "question",
            ) { Words(it) }
        },
        foot = {
            val yes = when (question) {
                is TrackingQuestion.MangaBaka -> MR.strings.neiro_tracking_yes
                is TrackingQuestion.Library -> MR.strings.neiro_tracking_library_yes
            }
            StartButton(stringResource(yes)) { answer(true) }
            SecondButton(stringResource(MR.strings.action_not_now)) { answer(false) }
        },
    )
}

@Composable
private fun Words(question: TrackingQuestion) = Column(Modifier.fillMaxWidth()) {
    val sides = Modifier.padding(horizontal = appLook.margin)
    if (question is TrackingQuestion.MangaBaka) MangaBakaFace(56.dp, sides.padding(top = 20.dp))
    Title(titleOf(question), sides.padding(top = 12.dp))
    when (question) {
        is TrackingQuestion.MangaBaka -> {
            val where = question.names.singleOrNull() ?: stringResource(MR.strings.neiro_tracking_yours)
            Line(stringResource(MR.strings.neiro_tracking_match_about, where), sides)
        }
        is TrackingQuestion.Library -> Box(sides) {
            // The room for the number, so nothing moves when it comes
            Line(libraryLine(question, ROOM), Modifier.alpha(0f).clearAndSetSemantics {})
            Line(libraryLine(question, question.count?.takeIf { it > 0 }))
        }
    }
}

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
private fun Line(text: String, modifier: Modifier = Modifier) = Text(
    text = text,
    modifier = modifier.padding(top = 4.dp),
    color = lookColors.ink,
    style = appLook.fitted(MaterialTheme.typography.bodyLarge, text).copy(lineBreak = LineBreak.Heading),
)

@Composable
private fun titleOf(question: TrackingQuestion): String = when (question) {
    is TrackingQuestion.MangaBaka -> stringResource(MR.strings.neiro_tracking_match_ask)
    is TrackingQuestion.Library -> stringResource(
        if (question.isMore) MR.strings.neiro_tracking_library_ask_more else MR.strings.neiro_tracking_library_ask,
        allOf(question.names),
    )
}

/** "AniList and Kitsu", "all 3 trackers" */
@Composable
internal fun allOf(names: List<String>): String = when (names.size) {
    1 -> names[0]
    2 -> stringResource(MR.strings.neiro_tracking_two, names[0], names[1])
    else -> stringResource(MR.strings.neiro_tracking_all, names.size)
}

/** Which series it is about, and with [count] how many. */
@Composable
private fun libraryLine(question: TrackingQuestion.Library, count: Int?): String {
    if (question.isMatching) {
        return if (count == null) {
            stringResource(MR.strings.neiro_tracking_linked)
        } else {
            stringResource(MR.strings.neiro_tracking_linked_count, count)
        }
    }
    val to = question.names.singleOrNull() ?: stringResource(MR.strings.neiro_tracking_one_of_these)
    return if (count == null) {
        stringResource(MR.strings.neiro_tracking_linked_to, to)
    } else {
        stringResource(MR.strings.neiro_tracking_linked_to_count, to, count)
    }
}

/** MangaBaka's picture. Words with its name are always beside it, and say it to TalkBack. */
@Composable
internal fun MangaBakaFace(size: Dp, modifier: Modifier = Modifier) =
    Image(painterResource(R.drawable.brand_mangabaka), contentDescription = null, modifier.size(size))

private const val ROOM = 888
