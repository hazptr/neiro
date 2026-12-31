package neiro.details

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo

/**
 * What a user made of one of a series' lists, never a copy of the whole: lines of their [own], the keys of those taken
 * [out] whoever sends them, and whether the source's count no more ([onlyMine]), later ones neither.
 */
@Serializable
@Immutable
data class ListEdit<T>(
    val own: List<Edit<T>> = emptyList(),
    val out: Set<String> = emptySet(),
    val onlyMine: Boolean = false,
)

/** A line of the list as its page shows it: struck out unless [isOn], and the user's [own] with where it came from. */
@Immutable
data class ListLine<T>(val value: T, val isOn: Boolean, val own: Edit<T>?)

/**
 * How one of the lists tells its lines apart ([key]) and what a proper line is ([clean], null for none). With a [name] a
 * line of the source's is taken out by that when no other has it, so that it stays out when the source changes the rest.
 */
class ListField<T> private constructor(
    private val key: (T) -> String,
    private val clean: (T) -> T?,
    private val name: ((T) -> String)? = null,
) {

    /** The [edit]ed list: own lines first, then all the source has [given], in its order. */
    fun lines(given: List<T>, edit: ListEdit<T>): List<ListLine<T>> {
        val own = edit.own.associateBy { key(it.value) }
        val source = given.distinctBy(key)
        val same = source.toSet()
        val mine = edit.own.filter { it.value !in same }
            .map { ListLine(it.value, isOn = key(it.value) !in edit.out, own = it) }
        return mine + source.map { value ->
            val replacing = own[key(value)]
            val counts = when {
                replacing != null -> replacing.value == value
                edit.onlyMine -> false
                else -> name?.invoke(value) !in edit.out
            }
            ListLine(value, isOn = counts && key(value) !in edit.out, own = null)
        }
    }

    /** The lines of [lines] that count. */
    fun shown(given: List<T>, edit: ListEdit<T>): List<T> =
        if (edit == ListEdit<T>()) given else lines(given, edit).filter { it.isOn }.map { it.value }

    /** [edit] with [lines] added, each once, where it has them already or takes them out too. */
    fun add(given: List<T>, edit: ListEdit<T>, lines: List<T>, from: Origin? = null): ListEdit<T> {
        val known = edit.own.mapTo(HashSet()) { key(it.value) }
        if (!edit.onlyMine) given.mapTo(known, key)
        val added = lines.mapNotNull(clean)
        return edit.copy(
            own = edit.own + added.filter { known.add(key(it)) }.map { Edit(it, from) },
            out = added.fold(edit.out) { out, line -> back(given, out, line) },
        )
    }

    /** Those of [lines] that [edit]ed list lacks, each once: none that was taken out, but after [clear] any again. */
    fun missing(given: List<T>, edit: ListEdit<T>, lines: List<T>): List<T> {
        val known = shown(given, edit).mapTo(HashSet(), key)
        if (!edit.onlyMine) known += edit.out
        return lines.mapNotNull(clean).filter { name?.invoke(it) !in known && known.add(key(it)) }
    }

    /** [edit] with [line] struck out. */
    fun takeOut(given: List<T>, edit: ListEdit<T>, line: T): ListEdit<T> {
        // An own line that the source has too is the source's again
        val own = if (line in given) edit.own.filter { it.value != line } else edit.own
        // While only the user's count that is all, the source's is out
        if (edit.onlyMine && own.size < edit.own.size) return edit.copy(own = own)
        return byName(given, edit.copy(own = own, out = edit.out + key(line)))
    }

    /** [edit] with the struck out [line] back, in the place of an own one that stood for it. */
    fun bringBack(given: List<T>, edit: ListEdit<T>, line: T): ListEdit<T> {
        val others = edit.own.filter { it.value == line || key(it.value) != key(line) }
        val isMissing = edit.onlyMine && line in given && others.none { it.value == line }
        return edit.copy(own = if (isMissing) others + Edit(line) else others, out = back(given, edit.out, line))
    }

    /** [edit] with [line] changed to [to]: an own one, with the source's struck out. */
    fun change(edit: ListEdit<T>, line: T, to: T): ListEdit<T> {
        val changed = clean(to)?.takeIf { it != line } ?: return edit
        val others = edit.own.filter { it.value == line || key(it.value) != key(changed) }
        val isOwn = others.any { it.value == line }
        return edit.copy(
            own = if (isOwn) others.map { if (it.value == line) Edit(changed) else it } else others + Edit(changed),
            out = edit.out.let { if (isOwn) it else it + key(line) } - key(changed),
        )
    }

    /** [edit] with every line struck out, and all the source adds later. */
    fun clear(given: List<T>, edit: ListEdit<T>): ListEdit<T> {
        val mine = edit.own.filter { it.value !in given }
        return ListEdit(own = mine, out = mine.mapTo(HashSet()) { key(it.value) }, onlyMine = true)
    }

    /** [edit] without what says nothing beside the source's list. */
    internal fun against(given: List<T>, edit: ListEdit<T>): ListEdit<T> {
        val (own, same) = edit.own.mapNotNull { line -> clean(line.value)?.let { line.copy(value = it) } }
            .distinctBy { key(it.value) }
            .partition { edit.onlyMine || it.value !in given }
        // The source's line has come to be what the user made of it
        val out = same.map { it.value }.filter { key(it) !in edit.out }
            .fold(edit.out) { out, line -> back(given, out, line) }
        return byName(given, edit.copy(own = own, out = out))
    }

    /** [edit] with those of the source's lines that are out or replaced taken out by their name, if only one has it. */
    private fun byName(given: List<T>, edit: ListEdit<T>): ListEdit<T> {
        if (name == null) return edit
        val own = edit.own.associateBy { key(it.value) }
        val alone = given.distinctBy(key).groupBy(name).filterValues { it.size == 1 }
        val out = alone.entries.fold(edit.out) { out, (its, lines) ->
            val line = lines.single()
            val replacing = own[key(line)]
            when {
                replacing != null -> if (replacing.value == line) out else out + its
                key(line) in out -> out - key(line) + its
                else -> out
            }
        }
        return edit.copy(out = out)
    }

    /** [out] without [line]. Others of the source's that were out by the same name stay out, each by itself. */
    private fun back(given: List<T>, out: Set<String>, line: T): Set<String> {
        val its = name?.invoke(line)
        if (its == null || its !in out || given.none { key(it) == key(line) }) return out - key(line)
        return out + given.filter { name(it) == its }.map(key) - setOf(its, key(line))
    }

    companion object {
        val Genre = ListField(::word, ::text)
        val AltTitles = ListField(::word, ::text)
        val Links = ListField<ExternalLink>(
            key = { it.url.trim() },
            clean = { link ->
                link.copy(label = link.label.trim(), url = link.url.trim())
                    .takeIf { it.label.isNotEmpty() && it.url.isNotEmpty() }
            },
        )
        val Info = ListField<ExtraInfo>(
            key = { "${word(it.label)}\n${word(it.value)}" },
            name = { word(it.label) },
            clean = { info ->
                ExtraInfo(info.label.trim(), info.value.trim())
                    .takeIf { it.label.isNotEmpty() && it.value.isNotEmpty() }
            },
        )

        private fun word(text: String) = text.trim().lowercase()

        private fun text(text: String) = text.trim().takeIf(String::isNotEmpty)
    }
}
