package neiro.browse

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.extension.model.Extension
import mihon.domain.extension.model.ContentWarning
import neiro.filters.normalizeForSearch
import tachiyomi.domain.source.model.Source
import tachiyomi.source.local.isLocal

/** Mihon's language code for sources in several languages, shown as "Multi". */
internal const val MULTI = "all"

/** The group of sources without a language of their own: the Local source. */
internal const val OTHER = "other"

/** What stands for a language where the list shows the updates waiting for the user. */
internal const val UPDATES = "neiro:updates"

/** One row of Browse's main list. */
@Immutable
internal sealed interface SourceEntry {
    val key: String
    val name: String

    /** The sources the row stands for, the one a tap opens first. */
    val sources: List<Source>

    /** The package of the extension the sources come from; null for the Local source. */
    val pkgName: String?

    /** A source of an extension with sources in one language, or the Local source. */
    data class Single(val source: Source, override val pkgName: String?) : SourceEntry {
        override val key = "source-${source.id}"
        override val name: String get() = source.name
        override val sources get() = listOf(source)
    }

    /** An extension with sources in several languages: one row, its sources in chip order. */
    data class Multi(override val pkgName: String, override val name: String, override val sources: List<Source>) :
        SourceEntry {
        override val key = "extension-$pkgName"

        /** The languages of [sources], in their order. */
        val languages: List<String> get() = sources.map { it.lang }.distinct()

        fun sourceFor(language: String): Source = sources.first { it.lang == language }
    }

    /**
     * A loaded extension with nothing to open, but still there to update or uninstall: it made no sources, or the
     * extension named [sameAs] has the same source ids and is the one used for them.
     */
    data class NoSources(
        override val pkgName: String,
        override val name: String,
        val sameAs: String? = null,
    ) : SourceEntry {
        override val key = "extension-$pkgName"
        override val sources get() = emptyList<Source>()
    }
}

/** A section of the main list: [language] is a source language code, [MULTI] or [OTHER]. */
@Immutable
internal data class SourceGroup(val language: String, val entries: List<SourceEntry>)

/** What the main list shows of a [BrowseHomeState]. */
@Immutable
internal class BrowseList(
    val groups: List<SourceGroup>,
    /** The rows of the updates, null while it shows sources. */
    val updates: List<Pair<Extension.Installed, SourceEntry>>?,
    val hidden: List<SourceEntry>,
    /** How many extensions Get sources has. */
    val offers: Int,
) {
    companion object {
        fun of(state: BrowseHomeState) = BrowseList(
            groups = groupSources(
                sources = state.sources,
                extensionOf = state.extensionOf,
                enabledLanguages = state.enabledLanguages,
                hiddenSources = state.hiddenSources,
                selected = state.selected,
                languageOrder = state.languageOrder,
                sourceless = state.sourceless,
            ),
            updates = if (state.selected == UPDATES) state.updates.map { it to state.updateEntry(it) } else null,
            hidden = state.hiddenSources.mapNotNull { state.entryOf[it] }
                .distinctBy { it.key }
                .sortedBy { it.name.lowercase() },
            offers = offersIn(state.browsableOffers, state.enabledLanguages).size,
        )
    }
}

/**
 * The installed sources by language. An extension whose sources span several languages is one [SourceEntry.Multi]
 * row in the [MULTI] group, shown when one of its languages is enabled; its other sources are still offered by its
 * chips, after the enabled ones. The Local source is always in [OTHER], and so is each loaded extension
 * without sources of its own ([sourceless]).
 *
 * [extensionOf] maps a source id to its extension's package and name. [selected] narrows the list to one language
 * chip (null: all): that language's group and the multi-language rows covering it, or just [MULTI].
 * [languageOrder] is the chip order, which also orders the groups and each row's chips.
 */
internal fun groupSources(
    sources: List<Source>,
    extensionOf: Map<Long, Pair<String, String>>,
    enabledLanguages: Set<String>,
    hiddenSources: Set<Long>,
    selected: String?,
    languageOrder: List<String>,
    sourceless: List<SourceEntry.NoSources> = emptyList(),
): List<SourceGroup> {
    val groups = LinkedHashMap<String, MutableList<SourceEntry>>()
    fun add(group: String, entry: SourceEntry) = groups.getOrPut(group) { mutableListOf() }.add(entry)
    fun rank(language: String) = when {
        language == selected -> -1
        language in languageOrder -> languageOrder.indexOf(language)
        else -> Int.MAX_VALUE
    }

    sources.filterNot { it.isLocal() }
        .groupBy { extensionOf[it.id]?.first }
        .forEach { (pkgName, extensionSources) ->
            val shown = extensionSources.filter { it.id !in hiddenSources }
            if (pkgName != null && extensionSources.map { it.lang }.distinct().size > 1) {
                if (shown.none { it.lang in enabledLanguages }) return@forEach
                if (selected != null && selected != MULTI && shown.none { it.lang == selected }) return@forEach
                val ordered = shown.sortedWith(compareBy<Source>({ rank(it.lang) }, { it.lang }))
                add(MULTI, SourceEntry.Multi(pkgName, extensionOf.getValue(ordered.first().id).second, ordered))
            } else {
                shown.filter { it.lang in enabledLanguages }.forEach { source ->
                    val group = source.lang.ifEmpty { OTHER }
                    if (selected == null || group == selected) add(group, SourceEntry.Single(source, pkgName))
                }
            }
        }
    sources.find { it.isLocal() }?.let { add(OTHER, SourceEntry.Single(it, null)) }
    sourceless.forEach { add(OTHER, it) }

    return groups.entries
        .sortedWith(
            compareBy<Map.Entry<String, MutableList<SourceEntry>>>(
                { it.key == OTHER },
                { languageOrder.indexOf(it.key).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE },
                { it.key },
            ),
        )
        .map { (language, entries) ->
            SourceGroup(language, entries.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }))
        }
}

/** The rows of the [loaded] extensions that [extensionOf] gives no source: they made none, or others have their ids. */
internal fun sourcelessEntries(
    loaded: List<Extension.Loaded>,
    extensionOf: Map<Long, Pair<String, String>>,
): List<SourceEntry.NoSources> = loaded
    .filter { ext -> ext.sources.none { extensionOf[it.id]?.first == ext.pkgName } }
    .map { ext ->
        val sameAs = ext.sources.firstNotNullOfOrNull { extensionOf[it.id]?.second }
        SourceEntry.NoSources(ext.pkgName, ext.name, sameAs)
    }

/** The one row of [extension], which may have several in the list or none. */
internal fun BrowseHomeState.updateEntry(extension: Extension.Installed): SourceEntry {
    val pkgName = extension.pkgName
    val rows = (extension as? Extension.Loaded)?.sources.orEmpty()
        .mapNotNull { entryOf[it.id] }
        .filter { it.pkgName == pkgName }
        .distinctBy { it.key }
    return when (rows.size) {
        0 -> sourceless.find { it.pkgName == pkgName } ?: SourceEntry.NoSources(pkgName, extension.name)
        1 -> rows.single()
        else -> SourceEntry.Multi(pkgName, extension.name, rows.flatMap { it.sources })
    }
}

/** Each source's row in [groups], by source id. */
internal fun entriesBySource(groups: List<SourceGroup>): Map<Long, SourceEntry> = buildMap {
    groups.forEach { group -> group.entries.forEach { entry -> entry.sources.forEach { put(it.id, entry) } } }
}

/** [this] row opening [sourceId] first, for a multi-language row reached through one of its sources. */
internal fun SourceEntry.startingWith(sourceId: Long): SourceEntry = when (this) {
    is SourceEntry.Multi -> copy(sources = sources.sortedBy { it.id != sourceId })
    is SourceEntry.Single, is SourceEntry.NoSources -> this
}

/** The chips' order: the enabled languages by [displayName], those in [first] before the others, [MULTI] after them. */
internal fun languageOrder(
    enabledLanguages: Set<String>,
    first: Set<String>,
    displayName: (String) -> String,
): List<String> =
    enabledLanguages.filter { it != MULTI && it != OTHER && it.isNotEmpty() }
        .sortedWith(compareBy({ it !in first }, displayName)) +
        listOfNotNull(MULTI.takeIf { it in enabledLanguages })

/**
 * The languages of [order] with a word over the list while all are on: those heading one of its [groups], and those
 * chosen [before] that an installed source has.
 */
internal fun languageWords(
    order: List<String>,
    before: Set<String>,
    groups: List<SourceGroup>,
    sources: List<Source>,
): List<String> {
    val headings = groups.mapTo(HashSet()) { it.language }
    val installed = sources.mapTo(HashSet()) { it.lang }
    return order.filter { it in headings || (it != MULTI && it in before && it in installed) }
}

/**
 * The pinned source ids in the user's pin order: [stored] (the order they were pinned in) first, then pins made
 * elsewhere by [name].
 */
internal fun pinOrder(pinned: Set<Long>, stored: List<Long>, name: (Long) -> String): List<Long> =
    stored.filter { it in pinned }.distinct() + (pinned - stored.toSet()).sortedBy { name(it).lowercase() }

/** The dock's icons (two rows of [perRow]) and the pins that don't fit, listed under them. */
internal fun <T> splitDock(pinned: List<T>, perRow: Int): Pair<List<T>, List<T>> {
    val fits = perRow.coerceAtLeast(1) * 2
    return pinned.take(fits) to pinned.drop(fits)
}

/** Icons per dock row: five on a phone, one more for each further 80 dp. */
internal fun dockColumns(widthDp: Int): Int = maxOf(5, widthDp / 80)

/**
 * The [items] with a name in [names] containing [query], best first by their best name: names starting with it, then
 * names with a word starting with it, then the rest, each by the first name.
 */
internal fun <T> rankByName(query: String, items: List<T>, names: (T) -> List<String>): List<T> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    fun rank(name: String) = when {
        !name.contains(q, ignoreCase = true) -> null
        name.startsWith(q, ignoreCase = true) -> 0
        name.split(' ', '-', '.', '_').any { word -> word.startsWith(q, ignoreCase = true) } -> 1
        else -> 2
    }
    return items
        .mapNotNull { item -> names(item).mapNotNull(::rank).minOrNull()?.let { item to it } }
        .sortedWith(compareBy({ it.second }, { names(it.first).first().lowercase() }))
        .map { it.first }
}

/** The names search matches a store's [extension] by: its own and its sources'. */
internal fun searchNames(extension: Extension.Available): List<String> =
    (listOf(extension.name) + extension.sources.map { it.name }).distinct()

/**
 * Library series per source id: those in [shown], which leaves out what locked views hide; null for a source of [all]
 * that has only hidden ones, so its extension isn't taken for unused and nothing says it has any.
 */
internal fun libraryCounts(all: List<Pair<Source, Long>>, shown: List<Pair<Source, Long>>): Map<Long, Int?> =
    all.associate { (source) -> source.id to null } + shown.associate { (source, count) -> source.id to count.toInt() }

/** Why an installed extension is disabled, or for a loaded one, why it's no longer offered. */
internal enum class DisabledReason {
    /** Signed with a store's key but no store lists it any more. */
    NotInStores,

    /** Signed with a key no added store uses, so never trusted. */
    OutsideStores,

    /** It can't be loaded at all (unsigned, an unsupported lib, a broken apk). */
    Broken,
}

/**
 * Why [this] needs the user: a disabled extension's reason, [DisabledReason.NotInStores] for a loaded one no store
 * lists any more, null otherwise. Extensions held back by the content warning setting get none: that is the user's
 * own choice.
 */
internal fun Extension.Installed.disabledReason(): DisabledReason? = when (this) {
    is Extension.Loaded -> DisabledReason.NotInStores.takeIf { isObsolete }
    is Extension.NotLoaded -> when (val r = reason) {
        is Extension.NotLoaded.Reason.Untrusted ->
            if (r.isObsolete) DisabledReason.NotInStores else DisabledReason.OutsideStores
        Extension.NotLoaded.Reason.Filtered -> null
        else -> DisabledReason.Broken
    }
}

/** A disabled extension in the Disabled sheet, with the library series its sources hold (null: not known). */
@Immutable
internal data class DisabledItem(
    val extension: Extension.NotLoaded,
    val reason: DisabledReason,
    val inLibrary: Int?,
)

/** The installed extensions that load no sources until the user acts, by name. */
internal fun disabledItems(
    installed: List<Extension.Installed>,
    inLibrary: (Extension.Installed) -> Int?,
): List<DisabledItem> = installed
    .filterIsInstance<Extension.NotLoaded>()
    .distinctBy { it.pkgName }
    .mapNotNull { extension -> extension.disabledReason()?.let { DisabledItem(extension, it, inLibrary(extension)) } }
    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.extension.name })

/** What "Remove N unused" uninstalls: disabled extensions known to have nothing in the library. */
internal fun removableUnused(items: List<DisabledItem>): List<Extension.NotLoaded> =
    items.filter { it.inLibrary == 0 }.map { it.extension }

/**
 * The stores' extensions to offer: not installed, allowed by the content warning setting, from a shown store. One row
 * per package and store key, by name.
 */
internal fun storeOffers(
    available: List<Extension.Available>,
    installedPackages: Set<String>,
    hiddenStores: Set<String>,
    allowed: (Extension.Available) -> Boolean,
): List<Extension.Available> = available
    .filter { it.pkgName !in installedPackages && it.store.indexUrl !in hiddenStores && allowed(it) }
    .distinctBy { it.pkgName to it.store.signingKey }
    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

/** The [offers] with a source in one of [languages] (all when null; [MULTI]: in every language, as in Mihon). */
internal fun offersIn(offers: List<Extension.Available>, languages: Set<String>?): List<Extension.Available> =
    if (languages == null) {
        offers
    } else {
        offers.filter { ext ->
            ext.sources.any { it.lang in languages } ||
                (ext.sources.isEmpty() && ext.lang in languages)
        }
    }

/** What search has from the stores: the matches it lists, and how many more there are elsewhere. */
@Immutable
internal data class StoreMatches(
    val shown: List<Extension.Available>,
    /** In stores left out, in the languages searched. */
    val inOtherStores: Int,
    /** In other languages, in any store. */
    val inOtherLanguages: Int,
)

/**
 * [matches] in [languages] (any when null) from the stores not in [hiddenStores], then, once asked for, those of the left
 * out stores ([withOtherStores]) and those in other languages ([withOtherLanguages]).
 */
internal fun storeMatches(
    matches: List<Extension.Available>,
    languages: Set<String>?,
    hiddenStores: Set<String>,
    withOtherStores: Boolean,
    withOtherLanguages: Boolean,
): StoreMatches {
    val inLanguages = offersIn(matches, languages)
    val (otherStores, own) = inLanguages.partition { it.store.indexUrl in hiddenStores }
    val otherLanguages = matches - inLanguages.toSet()
    return StoreMatches(
        shown = own + (if (withOtherStores) otherStores else emptyList()) +
            (if (withOtherLanguages) otherLanguages else emptyList()),
        inOtherStores = if (withOtherStores) 0 else otherStores.size,
        inOtherLanguages = if (withOtherLanguages) 0 else otherLanguages.size,
    )
}

/**
 * What Get sources lists from [offers]: the 18+ ones only when [showAdult], since the stores' alphabetical order
 * would otherwise open with them. The flag says whether any were among [offers], which is when the 18+ chip shows.
 */
internal fun browsableOffers(
    offers: List<Extension.Available>,
    showAdult: Boolean,
): Pair<List<Extension.Available>, Boolean> {
    val hasAdult = offers.any { it.contentWarning == ContentWarning.NSFW }
    val shown = if (showAdult) offers else offers.filter { it.contentWarning != ContentWarning.NSFW }
    return shown to hasAdult
}

/** The languages of its sources, or its own when the store names none. */
internal val Extension.Available.languages: List<String>
    get() = sources.map { it.lang }.ifEmpty { listOf(lang) }

/** The languages a store extension covers, for its row's language line: one code, or [MULTI]. */
internal fun Extension.Available.offerLanguage(): String =
    sources.map { it.lang }.distinct().singleOrNull() ?: lang

/**
 * [offers] in sections, one per language of [order] that has any, each extension under the first of them it
 * covers, so none is listed twice.
 */
internal fun offerSections(
    offers: List<Extension.Available>,
    order: List<String>,
): List<Pair<String, List<Extension.Available>>> {
    val byLanguage = offers.groupBy { ext ->
        val languages = ext.languages
        order.firstOrNull { it in languages } ?: ext.offerLanguage()
    }
    return byLanguage.entries
        .sortedBy { (language, _) -> order.indexOf(language).takeIf { it >= 0 } ?: Int.MAX_VALUE }
        .map { it.key to it.value }
}

/** A language the user can add to the chips, with how many sources offer it. */
internal data class LanguageOption(val code: String, val sources: Int)

/**
 * The languages to offer for the chips: those of [sourceLanguages] (one entry per source, installed or in the stores)
 * not in [shown], the device's [systemLanguages] first in their order, then by number of sources.
 */
internal fun addableLanguages(
    sourceLanguages: List<String>,
    shown: Set<String>,
    systemLanguages: List<String>,
): List<LanguageOption> {
    val system = systemLanguages.map { it.substringBefore('-').lowercase() }
    fun systemRank(code: String) = system.indexOf(code.substringBefore('-').lowercase()).let {
        if (it < 0) Int.MAX_VALUE else it
    }
    return sourceLanguages
        .filter { it.isNotEmpty() && it != OTHER && it !in shown }
        .groupingBy { it }.eachCount()
        .map { (code, count) -> LanguageOption(code, count) }
        .sortedWith(
            compareBy<LanguageOption> { systemRank(it.code) }
                .thenByDescending { it.sources }
                .thenBy { it.code },
        )
}

/** Whether [query] is in any of [names], ignoring case and accents; a blank query matches all. */
internal fun matchesLanguage(query: String, vararg names: String): Boolean {
    val wanted = query.trim().normalizeForSearch()
    return wanted.isEmpty() || names.any { wanted in it.normalizeForSearch() }
}

/** Whether [query] starts one of [names], ignoring case and accents: likely a source being looked for, not a title. */
internal fun startsAName(query: String, names: Sequence<String>): Boolean {
    val wanted = query.trim().normalizeForSearch()
    return wanted.isNotEmpty() && names.any { it.normalizeForSearch().startsWith(wanted) }
}

/** [entries] with those holding a [pinned] source first, in pin order; the rest keep their order. */
internal fun pinnedFirst(entries: List<SourceEntry>, pinned: List<Long>): List<SourceEntry> {
    fun pinIndex(entry: SourceEntry) = entry.sources.minOfOrNull { source ->
        pinned.indexOf(source.id).let { if (it < 0) Int.MAX_VALUE else it }
    } ?: Int.MAX_VALUE
    return entries.sortedBy(::pinIndex)
}

/**
 * What a source sheet is about: a source (its row opening it first) or an extension by package, for one that is
 * disabled or has no sources.
 */
internal sealed interface SheetTarget {
    data class Entry(val sourceId: Long) : SheetTarget
    data class Package(val pkgName: String) : SheetTarget

    companion object {
        fun save(target: SheetTarget?): String? = when (target) {
            is Entry -> "s:${target.sourceId}"
            is Package -> "p:${target.pkgName}"
            null -> null
        }

        fun restore(saved: String?): SheetTarget? = when {
            saved == null -> null
            saved.startsWith("s:") -> saved.removePrefix("s:").toLongOrNull()?.let(::Entry)
            else -> Package(saved.removePrefix("p:"))
        }
    }
}

/** What a source sheet shows. */
@Immutable
internal data class SheetModel(
    val name: String,
    /** The row, opening the source the sheet is for; null for an extension without sources loaded. */
    val entry: SourceEntry?,
    val extension: Extension.Installed?,
    /** Set for a disabled extension: it leads with why, then Migrate and Trust. */
    val disabled: DisabledReason?,
    /** Library series of its sources; null when they aren't known (a disabled extension never seen loaded). */
    val inLibrary: Int?,
    /** Its sources that hold library series. */
    val libraryIds: List<Long>,
) {
    val first: Source? get() = entry?.sources?.firstOrNull()
}

/**
 * The sheet for [target], or null once there's nothing to show (uninstalled). A disabled extension that gets trusted
 * becomes its sources' sheet as soon as they're registered, its loaded self until then.
 */
internal fun BrowseHomeState.sheetModel(target: SheetTarget): SheetModel? {
    val entry = when (target) {
        is SheetTarget.Entry -> entryOf[target.sourceId]?.startingWith(target.sourceId)
        is SheetTarget.Package -> loaded[target.pkgName]?.sources?.firstNotNullOfOrNull { source ->
            entryOf[source.id]?.takeIf { it.pkgName == target.pkgName }?.startingWith(source.id)
        }
    }
    val pkgName = entry?.pkgName ?: (target as? SheetTarget.Package)?.pkgName
    val extension = pkgName?.let { pkg -> loaded[pkg] ?: installed.find { it.pkgName == pkg } }
    if (entry == null && extension == null) return null
    val ids = when {
        // The Local source
        extension == null -> entry!!.sources.mapTo(HashSet()) { it.id }
        // The series of its source ids are read through another extension
        sourceless.any { it.pkgName == pkgName } -> emptySet()
        // A disabled extension's may not be known
        else -> sourceIds(extension)
    }
    return SheetModel(
        name = entry?.name ?: extension!!.name,
        entry = entry,
        extension = extension,
        disabled = (extension as? Extension.NotLoaded)?.disabledReason(),
        inLibrary = ids?.let(::inLibrary),
        libraryIds = ids.orEmpty().filter { (inLibrary[it] ?: 0) > 0 },
    )
}
