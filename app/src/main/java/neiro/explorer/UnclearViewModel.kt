package neiro.explorer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.domain.ui.UiPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toLocalDateTime
import neiro.downloads.UnclearChoice
import neiro.library.HiddenSeries
import neiro.look.counted
import neiro.look.dotted
import neiro.pill.PillMessage
import neiro.pill.PillMessages
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import kotlin.time.Instant

/**
 * Asks which chapter unclear files are, one after another, as long as the screen it is on. What the user does comes with
 * the question it was meant for, and is nothing once another is asked: the old one is still seen as it goes.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class UnclearViewModel(
    private val context: Context,
    private val explorer: DownloadsExplorer,
    private val pages: UnclearPages,
    private val messages: PillMessages,
    private val uiPreferences: UiPreferences,
) : ViewModel() {

    /**
     * The [question] asked now, null for none, of [round]. [isWorking]: an answer is being stored, and the next one
     * waits for it. [hasFailed]: the last one wasn't.
     */
    internal data class State(
        val round: UnclearRound = UnclearRound(),
        val question: UnclearQuestion? = null,
        val isWorking: Boolean = false,
        val hasFailed: Boolean = false,
    )

    private val mutableState = MutableStateFlow(State())
    internal val state: StateFlow<State> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            HiddenSeries.hidden.collect { hidden ->
                if (state.value.question?.isOf(hidden) == true) close()
            }
        }
    }

    internal fun ask(files: List<UnclearFile>) = work(asked = null) { next(UnclearRound(files)) }

    internal fun give(asked: UnclearQuestion, choice: UnclearChoice) =
        answer(asked, UnclearAnswer.MATCHED) { series, file -> explorer.give(series, file, choice) }

    internal fun leave(asked: UnclearQuestion) = answer(asked, UnclearAnswer.LEFT, explorer::leave)

    internal fun delete(asked: UnclearQuestion) = answer(asked, UnclearAnswer.DELETED) { series, file ->
        explorer.delete(listOf(ExplorerSelection(series, listOf(file))), isQuiet = true)
    }

    internal fun undo(asked: UnclearQuestion) = undo(asked, state.value.round)

    /** The rest is asked about another time. */
    fun close() = mutableState.update { State(isWorking = it.isWorking) }

    private fun answer(
        asked: UnclearQuestion,
        answer: UnclearAnswer,
        store: suspend (ExplorerSeries, ExplorerChapter) -> Boolean,
    ) = work(asked) {
        val round = state.value.round
        val (series, file) = asked.file
        val isStored = store(series, file)
        // Closed meanwhile
        if (state.value.question !== asked) return@work
        // What it was asked with may no longer be so
        if (isStored) next(round.answered(answer)) else next(round, hasFailed = true)
    }

    /** [asked]: null once the round was over. */
    private fun undo(asked: UnclearQuestion?, round: UnclearRound) = work(asked) {
        if (!round.canUndo) return@work
        val back = round.undone()
        val isStored = putBack(back) ?: return@work
        when {
            state.value.question !== asked -> Unit
            isStored -> next(back)
            asked == null -> say(round)
            else -> mutableState.update { it.copy(hasFailed = true) }
        }
    }

    /** The file [round] is at is unclear again. Whether that worked; null when its series is hidden now. */
    @IgnorableReturnValue
    private suspend fun putBack(round: UnclearRound): Boolean? {
        val (series, file) = round.file ?: return null
        if (series.manga?.let { HiddenSeries.awaitIsHidden(it.id) } != false) return null
        return explorer.askAgain(series, file)
    }

    /** One thing after another, while [asked] is. What has begun is brought to its end, also when the screen goes. */
    private fun work(asked: UnclearQuestion?, block: suspend () -> Unit) {
        if (state.value.isWorking || state.value.question !== asked) return
        mutableState.update { it.copy(isWorking = true, hasFailed = false) }
        val _ = viewModelScope.launch {
            withContext(NonCancellable) { block() }
            mutableState.update { it.copy(isWorking = false) }
        }
    }

    /**
     * Asks about the file [from] is at, or the first after it that is still unclear; without any it is over. [hasFailed]:
     * the answer to it wasn't stored.
     */
    private suspend fun next(from: UnclearRound, hasFailed: Boolean = false) {
        val before = state.value.question
        var round = from
        while (true) {
            val file = round.file ?: break
            val hidden = HiddenSeries.awaitHidden() ?: return close()
            val question = question(file, hidden)
            when {
                state.value.question !== before -> return

                // Locked meanwhile
                HiddenSeries.awaitHidden() != hidden -> continue

                file.first.manga?.id in hidden -> return close()

                question == null -> round = round.skipped()

                else -> return mutableState.update {
                    it.copy(round = round, question = question, hasFailed = hasFailed && round === from)
                }
            }
        }
        close()
        say(round)
    }

    /** Null once [file] isn't unclear any more. Without a chapter it could be, it can still be left or deleted. */
    private suspend fun question(file: UnclearFile, hidden: Set<Long>): UnclearQuestion? =
        withContext(Dispatchers.Default) {
            val (series, chapter) = file
            if (!explorer.isUnclear(series, chapter)) return@withContext null
            val choices = explorer.choices(series, chapter, hidden)
            val dates = choices.associateWith { it.chapter.dateUpload?.let(::date) }
            val titles = ChoiceTitle.of(choices, dates::get)
            val hasNames = choices.distinctBy { it.chapter.name }.size > 1
            UnclearQuestion(
                file = file,
                pages = pages.of(file),
                choices = choices.zip(titles) { choice, title ->
                    UnclearQuestion.Choice(
                        of = choice,
                        title = title,
                        name = choice.chapter.name.takeIf { hasNames && title !is ChoiceTitle.Name },
                        date = dates[choice],
                        pages = pages.of(choice, isOneOfMany = choices.size > FEW),
                    )
                },
            )
        }

    private val dateFormat by lazy {
        UiPreferences.dateFormat(uiPreferences.dateFormat.get(), context.resources.configuration.locales[0])
    }

    internal fun date(at: Instant): String =
        dateFormat.format(at.toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date.toJavaLocalDate())

    /** "9 matched · 2 unclear · 1 deleted", with a way back into the last question. */
    private fun say(round: UnclearRound) {
        val text = listOfNotNull(
            context.counted(MR.plurals.neiro_match_matched, round.count(UnclearAnswer.MATCHED)),
            context.counted(MR.plurals.neiro_unclear_left, round.count(UnclearAnswer.LEFT)),
            context.counted(MR.plurals.neiro_unclear_deleted, round.count(UnclearAnswer.DELETED)),
        ).dotted().ifEmpty { return }
        val undo = PillMessage.Action(context.stringResource(MR.strings.neiro_action_undo)) {
            if (viewModelScope.isActive) undo(asked = null, round) else explorer.start { putBack(round.undone()) }
        }
        val _ = messages.messages.trySend(PillMessage(text, undo.takeIf { round.canUndo }))
    }
}

/** Chapters that are mostly all on screen at once. */
private const val FEW = 6

/** Whether it shows anything of the series [hidden]. */
private fun UnclearQuestion.isOf(hidden: Set<Long>): Boolean =
    file.first.manga?.id in hidden || choices.any { it.of.manga.id in hidden }
