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
import kotlinx.coroutines.Job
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
import neiro.library.HiddenSeries
import neiro.look.counted
import neiro.look.dotted
import neiro.migration.MigrationMessage
import neiro.migration.MigrationMessages
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import kotlin.time.Instant

/** Asks which chapter unclear files are, one after another, as long as the screen it is on. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class UnclearViewModel(
    private val context: Context,
    private val explorer: DownloadsExplorer,
    private val pages: UnclearPages,
    private val messages: MigrationMessages,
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

    private var working: Job? = null

    init {
        viewModelScope.launch {
            HiddenSeries.hidden.collect { hidden ->
                if (state.value.question?.isOf(hidden) == true) close()
            }
        }
    }

    internal fun ask(files: List<UnclearFile>) = work { next(UnclearRound(files)) }

    internal fun give(choice: UnclearChoice) =
        answer(UnclearAnswer.MATCHED) { series, file -> explorer.give(series, file, choice) }

    fun leave() = answer(UnclearAnswer.LEFT, explorer::leave)

    fun delete() = answer(UnclearAnswer.DELETED) { series, file ->
        explorer.delete(listOf(ExplorerSelection(series, listOf(file))), isQuiet = true)
    }

    fun undo() = undo(state.value.round)

    /** The rest is asked about another time. */
    fun close() = mutableState.update { State(isWorking = it.isWorking) }

    private fun answer(answer: UnclearAnswer, store: suspend (ExplorerSeries, ExplorerChapter) -> Boolean) = work {
        val (round, asked) = state.value
        val (series, file) = round.file ?: return@work
        val isStored = store(series, file)
        // Closed meanwhile
        if (state.value.question !== asked) return@work
        if (isStored) next(round.answered(answer)) else mutableState.update { it.copy(hasFailed = true) }
    }

    private fun undo(round: UnclearRound) = work {
        if (!round.canUndo) return@work
        val asked = state.value.question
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

    /** One thing after another. What has begun is brought to its end, also when the screen goes. */
    private fun work(block: suspend () -> Unit) {
        if (working?.isActive == true) return
        mutableState.update { it.copy(isWorking = true, hasFailed = false) }
        working = viewModelScope.launch {
            withContext(NonCancellable) { block() }
            mutableState.update { it.copy(isWorking = false) }
        }
    }

    /** Asks about the file [from] is at, or the first after it that still may be a chapter; without any it is over. */
    private suspend fun next(from: UnclearRound) {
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

                else -> return mutableState.update { it.copy(round = round, question = question) }
            }
        }
        close()
        say(round)
    }

    private suspend fun question(file: UnclearFile, hidden: Set<Long>): UnclearQuestion? =
        withContext(Dispatchers.Default) {
            val (series, chapter) = file
            val choices = explorer.choices(series, chapter, hidden).ifEmpty { return@withContext null }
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
                        pages = pages.of(choice, series),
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
        val undo = MigrationMessage.Action(context.stringResource(MR.strings.neiro_action_undo)) {
            if (viewModelScope.isActive) undo(round) else explorer.start { putBack(round.undone()) }
        }
        val _ = messages.messages.trySend(MigrationMessage(text, undo.takeIf { round.canUndo }))
    }
}

/** Whether it shows anything of the series [hidden]. */
private fun UnclearQuestion.isOf(hidden: Set<Long>): Boolean =
    file.first.manga?.id in hidden || choices.any { it.of.manga.id in hidden }
