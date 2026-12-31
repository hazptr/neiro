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

/** How one of the lists tells its lines apart ([key]) and what a proper line is ([clean], null for none). */
class ListField<T> private constructor(private val key: (T) -> String, private val clean: (T) -> T?) {

    /** The [edit]ed list: own lines first, then all the source has [given], in its order. */
    fun lines(given: List<T>, edit: ListEdit<T>): List<ListLine<T>> {
        val own = edit.own.associateBy { key(it.value) }
        val source = given.distinctBy(key)
        val same = source.toSet()
        val mine = edit.own.filter { it.value !in same }
            .map { ListLine(it.value, isOn = key(it.value) !in edit.out, own = it) }
        return mine + source.map { value ->
            val replacing = own[key(value)]
            val counts = if (replacing == null) !edit.onlyMine else replacing.value == value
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
            out = edit.out - added.mapTo(HashSet(), key),
        )
    }

    /** [edit] with [line] struck out. */
    fun takeOut(given: List<T>, edit: ListEdit<T>, line: T): ListEdit<T> =
        // The source's own line, brought back while only the user's count, is the source's again
        if (edit.onlyMine && line in given && edit.own.any { it.value == line }) {
            edit.copy(own = edit.own.filter { it.value != line })
        } else {
            edit.copy(out = edit.out + key(line))
        }

    /** [edit] with the struck out [line] back, in the place of an own one that stood for it. */
    fun bringBack(given: List<T>, edit: ListEdit<T>, line: T): ListEdit<T> {
        val others = edit.own.filter { it.value == line || key(it.value) != key(line) }
        val isMissing = edit.onlyMine && line in given && others.none { it.value == line }
        return edit.copy(own = if (isMissing) others + Edit(line) else others, out = edit.out - key(line))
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
    internal fun against(given: List<T>, edit: ListEdit<T>): ListEdit<T> = edit.copy(
        own = edit.own.mapNotNull { line -> clean(line.value)?.let { line.copy(value = it) } }
            .distinctBy { key(it.value) }
            .filter { edit.onlyMine || it.value !in given },
    )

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
            clean = { info ->
                ExtraInfo(info.label.trim(), info.value.trim())
                    .takeIf { it.label.isNotEmpty() && it.value.isNotEmpty() }
            },
        )

        private fun word(text: String) = text.trim().lowercase()

        private fun text(text: String) = text.trim().takeIf(String::isNotEmpty)
    }
}
