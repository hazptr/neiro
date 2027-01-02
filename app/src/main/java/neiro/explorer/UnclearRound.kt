package neiro.explorer

import neiro.downloads.UnclearChoice
import neiro.story.numberOf

/** A file to ask about, and its series. */
internal typealias UnclearFile = Pair<ExplorerSeries, ExplorerChapter>

/** The unclear [files] as Manage downloads' row names them. */
internal class UnclearFiles(val files: List<UnclearFile>) {
    val series: Int = files.distinctBy { it.first.key }.size
    val bytes: Long = files.sumOf { it.second.bytes.coerceAtLeast(0) }
    val isSizeKnown: Boolean = files.all { it.second.bytes >= 0 }
}

internal enum class UnclearAnswer { MATCHED, LEFT, DELETED }

/** Unclear [files] asked about one after another: which it is [at], and the [answers] so far with the places they were for. */
internal data class UnclearRound(
    val files: List<UnclearFile> = emptyList(),
    val at: Int = 0,
    val answers: List<Pair<Int, UnclearAnswer>> = emptyList(),
) {
    /** The one it is at, its series without the files deleted since; null once all were asked about. */
    val file: UnclearFile?
        get() = files.getOrNull(at)?.let { (series, file) ->
            val gone = answers.filter { it.second == UnclearAnswer.DELETED }.map { files[it.first] }
                .filter { it.first.ref == series.ref }.mapTo(HashSet()) { it.second.file }
            series.copy(chapters = series.chapters.filter { it.file !in gone }) to file
        }

    /** A deleted file can't come back, so neither does what was said before it. */
    val canUndo: Boolean get() = answers.isNotEmpty() && answers.last().second != UnclearAnswer.DELETED

    fun answered(answer: UnclearAnswer) = copy(at = at + 1, answers = answers + (at to answer))

    /** The file isn't unclear any more. */
    fun skipped() = copy(at = at + 1)

    fun undone() = copy(at = answers.last().first, answers = answers.dropLast(1))

    fun count(answer: UnclearAnswer): Int = answers.count { it.second == answer }
}

/** What tells a chapter from the others a file may be. */
internal sealed interface ChoiceTitle {
    data class Number(val number: String) : ChoiceTitle
    data class After(val number: String) : ChoiceTitle
    data class Date(val date: String) : ChoiceTitle

    /** Nothing does. */
    data class Name(val name: String) : ChoiceTitle

    companion object {
        /** For each of [choices] its number, where they all have one of their own, else its place, else its [date]. */
        fun of(choices: List<UnclearChoice>, date: (UnclearChoice) -> String?): List<ChoiceTitle> {
            fun apart(of: (UnclearChoice) -> String?): List<String>? =
                choices.mapNotNull(of).takeIf { it.size == choices.size && it.distinct().size == it.size }
            return apart { numberOf(it.chapter) }?.map(::Number)
                ?: apart { choice -> choice.before?.let(::numberOf) }?.map(::After)
                ?: apart(date)?.map(::Date)
                ?: choices.map { Name(it.chapter.name) }
        }
    }
}
