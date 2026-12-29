package neiro.track

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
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
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** What there is to ask about tracking ([TrackingAnswers.open]), one question at a time. */
@Serializable
data object TrackingQuestionsRoute : NavKey

/** One of the two questions, and what its words need. */
internal sealed interface TrackingQuestion {

    data object MangaBaka : TrackingQuestion

    /** [names] are the new trackers, [count] how many series would follow, null until it is known. */
    data class Library(val names: List<String>, val count: Int?) : TrackingQuestion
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
            asked.asksMangaBaka -> TrackingQuestion.MangaBaka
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
            TrackingQuestion.MangaBaka -> {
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
            mutableQuestion.value = TrackingQuestion.MangaBaka
            return false
        }
        isOver = true
        val left = answers.openNow()
        if (left.asksMangaBaka) auto.matchWithMangaBaka(false)
        if (left.trackers.isNotEmpty()) auto.trackLibrary(left.trackers, false)
        return true
    }

    /** For the question on show: before it is, the number would have nowhere to go. */
    private fun count() {
        counting?.cancel()
        counting = viewModelScope.launch {
            val count = withContext(Dispatchers.Default) { auto.countLibrary(asked.trackers) }
            mutableQuestion.update { if (it is TrackingQuestion.Library) it.copy(count = count) else it }
        }
    }

    private fun library() =
        TrackingQuestion.Library(answers.ownTrackers().filter { it.id in asked.trackers }.map { it.name }, count = null)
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
                TrackingQuestion.MangaBaka -> MR.strings.neiro_tracking_yes
                is TrackingQuestion.Library -> MR.strings.action_track
            }
            StartButton(stringResource(yes)) { answer(true) }
            SecondButton(stringResource(MR.strings.action_not_now)) { answer(false) }
        },
    )
}

@Composable
private fun Words(question: TrackingQuestion) = Column(Modifier.fillMaxWidth()) {
    val sides = Modifier.padding(horizontal = appLook.margin)
    if (question == TrackingQuestion.MangaBaka) MangaBakaFace(56.dp, sides.padding(top = 20.dp))
    Title(titleOf(question), sides.padding(top = 12.dp))
    val line = when (question) {
        TrackingQuestion.MangaBaka -> stringResource(MR.strings.neiro_tracking_match_about)
        is TrackingQuestion.Library -> question.count?.takeIf { it > 0 }
            ?.let { pluralStringResource(MR.plurals.neiro_tracking_linked_count, it, it) }
            ?: stringResource(MR.strings.neiro_tracking_linked)
    }
    Text(
        text = line,
        modifier = sides.padding(top = 4.dp),
        color = lookColors.ink,
        style = appLook.fitted(MaterialTheme.typography.bodyLarge, line).copy(lineBreak = LineBreak.Heading),
    )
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
private fun titleOf(question: TrackingQuestion): String = when (question) {
    TrackingQuestion.MangaBaka -> stringResource(MR.strings.neiro_tracking_match_ask)
    is TrackingQuestion.Library ->
        stringResource(MR.strings.neiro_tracking_library_ask, question.names.joinToString())
}

/** MangaBaka's picture. Words with its name are always beside it, and say it to TalkBack. */
@Composable
internal fun MangaBakaFace(size: Dp, modifier: Modifier = Modifier) =
    Image(painterResource(R.drawable.brand_mangabaka), contentDescription = null, modifier.size(size))

/** Its name, whatever the language. */
internal const val MANGABAKA = "MangaBaka"
