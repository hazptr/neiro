package neiro.browse

import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR

class BrowseModelTest {

    private fun store(key: String, url: String = "https://example.org/$key.json") = ExtensionStore(
        indexUrl = url,
        name = key,
        badgeLabel = key,
        signingKey = key,
        contact = ExtensionStore.Contact("https://example.org", null),
        isLegacy = false,
        extensionListUrl = null,
        iconUrl = null,
    )

    private val main = store("main")

    private fun listing(
        pkg: String,
        name: String,
        lang: String,
        vararg langs: String,
        store: ExtensionStore = main,
        warning: ContentWarning = ContentWarning.SAFE,
    ) = Extension.Available(
        name = name,
        pkgName = pkg,
        versionName = "1.6.1",
        versionCode = 1,
        libVersion = 1.6,
        lang = lang,
        contentWarning = warning,
        sources = langs.mapIndexed { i, l -> Extension.Available.Source(pkg.hashCode().toLong() + i, l, name, "") },
        apkUrl = "https://example.org/$pkg.apk",
        iconUrl = "https://example.org/$pkg.png",
        store = store,
    )

    private fun source(id: Long, name: String, lang: String) =
        Source(id, lang, name, supportsLatest = true, isStub = false)

    private fun notLoaded(pkg: String, name: String, reason: Extension.NotLoaded.Reason) = Extension.NotLoaded(
        name = name,
        pkgName = pkg,
        versionName = "1.6.2",
        versionCode = 2,
        isShared = true,
        contentWarning = ContentWarning.SAFE,
        signatures = listOf("other"),
        reason = reason,
    )

    private val local = source(0, "Local source", "other")
    private val alpha = source(1, "Alpha", "en")
    private val beta = source(2, "beta", "en")
    private val gamma = source(3, "Gamma", "ja")
    private val omniEn = source(10, "Omni", "en")
    private val omniJa = source(11, "Omni", "ja")
    private val omniEs = source(12, "Omni", "es")
    private val delta = source(20, "Delta", "all")

    private val sources = listOf(local, alpha, beta, gamma, omniEn, omniJa, omniEs, delta)
    private val extensionOf = mapOf(
        1L to ("ext.alpha" to "Alpha"),
        2L to ("ext.beta" to "beta"),
        3L to ("ext.gamma" to "Gamma"),
        10L to ("ext.omni" to "Omni"),
        11L to ("ext.omni" to "Omni"),
        12L to ("ext.omni" to "Omni"),
        20L to ("ext.delta" to "Delta"),
    )
    private val order = listOf("en", "ja", MULTI)

    private fun group(
        enabled: Set<String> = setOf("en", "ja", MULTI),
        hidden: Set<Long> = emptySet(),
        selected: String? = null,
    ) = groupSources(sources, extensionOf, enabled, hidden, selected, order)

    @Test
    fun `sources group by language in chip order, multi-language extensions as one row, Local last`() {
        val groups = group()
        groups.map { it.language } shouldBe listOf("en", "ja", MULTI, OTHER)
        groups[0].entries.map { it.name } shouldBe listOf("Alpha", "beta")
        groups[1].entries.map { it.name } shouldBe listOf("Gamma")
        groups[2].entries.map { it.key } shouldBe listOf("source-20", "extension-ext.omni")
        groups[3].entries shouldBe listOf(SourceEntry.Single(local, null))
    }

    @Test
    fun `a multi-language row lists its enabled languages first, in chip order, and opens the first`() {
        val omni = group().first { it.language == MULTI }.entries.filterIsInstance<SourceEntry.Multi>().single()
        omni.languages shouldBe listOf("en", "ja", "es")
        omni.sources.first() shouldBe omniEn
        omni.sourceFor("es") shouldBe omniEs
    }

    @Test
    fun `a selected language narrows to its group and the multi-language rows covering it, which open it first`() {
        val groups = group(selected = "ja")
        groups.map { it.language } shouldBe listOf("ja", MULTI, OTHER)
        val omni = groups[1].entries.single() as SourceEntry.Multi
        omni.sources.first() shouldBe omniJa
    }

    @Test
    fun `a multi-language extension shows when one of its languages is enabled, hidden sources drop out`() {
        group(enabled = setOf("es")).flatMap { it.entries }.map { it.key } shouldBe
            listOf("extension-ext.omni", "source-0")
        group(enabled = setOf("fr")).flatMap { it.entries }.map { it.key } shouldBe listOf("source-0")
        val omni = group(hidden = setOf(11L)).flatMap { it.entries }.filterIsInstance<SourceEntry.Multi>().single()
        omni.languages shouldBe listOf("en", "es")
        group(hidden = setOf(1L)).first().entries.map { it.name } shouldBe listOf("beta")
    }

    @Test
    fun `languages order by name with Multi after them`() {
        val names = mapOf("en" to "English", "es" to "Español", "ja" to "日本語")
        val all = setOf(MULTI, "ja", "en", "es", OTHER, "")
        languageOrder(all, emptySet(), names::getValue) shouldBe listOf("en", "es", "ja", MULTI)
        // Those chosen before all
        languageOrder(all, setOf("ja", "es", MULTI), names::getValue) shouldBe listOf("es", "ja", "en", MULTI)
    }

    @Test
    fun `with all languages the words are the list's headings and the installed ones chosen before`() {
        fun words(before: Set<String>?, hidden: Set<Long> = emptySet()) = BrowseHomeState(
            sources = sources,
            extensionOf = extensionOf,
            languageOrder = listOf("es", "en", "ja", MULTI),
            enabledLanguages = sources.mapTo(HashSet()) { it.lang },
            languagesBefore = before,
            hiddenSources = hidden,
        ).languageWords
        words(before = null) shouldBe listOf("es", "en", "ja", MULTI)
        // Spanish is only in an extension of several languages
        words(before = emptySet()) shouldBe listOf("en", "ja", MULTI)
        words(before = setOf("es", "fr")) shouldBe listOf("es", "en", "ja", MULTI)
        // Nor has a hidden source a heading
        words(before = emptySet(), hidden = setOf(3L)) shouldBe listOf("en", MULTI)
    }

    @Test
    fun `with all languages nothing left is never put down to them`() {
        val state = BrowseHomeState(available = listOf(listing("a", "A", "ja", "ja")), languagesBefore = emptySet())
        nothingToGet(state) shouldBe MR.strings.neiro_browse_none_left
        nothingToGet(state.copy(languagesBefore = null)) shouldBe MR.strings.neiro_browse_none_in_languages
    }

    @Test
    fun `pins keep the order they were made in, others after by name`() {
        val names = mapOf(1L to "Zeta", 2L to "Alpha", 3L to "Mid", 4L to "Beta")
        pinOrder(setOf(1, 2, 3, 4), stored = listOf(3, 1, 9), name = { names.getValue(it) }) shouldBe
            listOf(3L, 1L, 2L, 4L)
    }

    @Test
    fun `the dock holds two rows and lists the rest`() {
        val pinned = (1..13).toList()
        splitDock(pinned, perRow = 5) shouldBe ((1..10).toList() to listOf(11, 12, 13))
        splitDock(pinned.take(7), perRow = 5) shouldBe (pinned.take(7) to emptyList())
        splitDock(pinned, perRow = 7) shouldBe (pinned to emptyList())
        dockColumns(411) shouldBe 5
        dockColumns(840) shouldBe 10
    }

    @Test
    fun `search ranks names starting with the query, then words starting with it, then the rest`() {
        val names = listOf("Read Comics", "ComicHub", "Tocomic", "Bolt", "Comic Plus", "comicstand")
        rankByName("comic", names) { listOf(it) } shouldBe
            listOf("Comic Plus", "ComicHub", "comicstand", "Read Comics", "Tocomic")
        rankByName("  ", names) { listOf(it) } shouldBe emptyList()
    }

    @Test
    fun `search finds a source by its extension's name and a store extension by its sources' names`() {
        val arabic = source(1, "\u0642\u0635\u0635 \u0645\u0635\u0648\u0631\u0629", "ar")
        val other = source(2, "Hubble", "en")
        val state = BrowseHomeState(
            extensionOf = mapOf(1L to ("ext.storyhub" to "StoryHub"), 2L to ("ext.hubble" to "Hubble")),
        )
        val entries = listOf(SourceEntry.Single(arabic, "ext.storyhub"), SourceEntry.Single(other, "ext.hubble"))
        rankByName("storyhub", entries, state::searchNames).map { it.name } shouldBe listOf(arabic.name)
        // Ranked by the best matching name, ordered by the shown one
        rankByName("hub", entries, state::searchNames).map { it.name } shouldBe listOf(other.name, arabic.name)

        val offer = listing("ext.storyhub", "StoryHub", "ar", "ar").copy(
            sources = listOf(Extension.Available.Source(1, "ar", arabic.name, "")),
        )
        rankByName("\u0642\u0635\u0635", listOf(offer), ::searchNames) shouldBe listOf(offer)
    }

    @Test
    fun `disabled lists untrusted by reason and not loaded ones, never the content warning filter`() {
        val orphan = notLoaded("ext.orphan", "Orphan", Extension.NotLoaded.Reason.Untrusted("h", isObsolete = true))
        val outside = notLoaded("ext.outside", "Outside", Extension.NotLoaded.Reason.Untrusted("h", isObsolete = false))
        val broken = notLoaded("ext.broken", "Broken", Extension.NotLoaded.Reason.UnsupportedLibVersion)
        val filtered = notLoaded("ext.filtered", "Filtered", Extension.NotLoaded.Reason.Filtered)
        val counts = mapOf("ext.orphan" to 12, "ext.outside" to 0)
        val items = disabledItems(listOf(outside, filtered, orphan, broken)) { counts[it.pkgName] }
        items shouldBe listOf(
            DisabledItem(broken, DisabledReason.Broken, null),
            DisabledItem(orphan, DisabledReason.NotInStores, 12),
            DisabledItem(outside, DisabledReason.OutsideStores, 0),
        )
        // One whose series aren't known stays
        removableUnused(items) shouldBe listOf(outside)
    }

    @Test
    fun `an extension whose only series a locked view hides isn't unused, nor does it say so`() {
        val untrusted = Extension.NotLoaded.Reason.Untrusted("h", isObsolete = false)
        val locked = notLoaded("ext.locked", "Locked", untrusted)
        val partly = notLoaded("ext.partly", "Partly", untrusted)
        val empty = notLoaded("ext.empty", "Empty", untrusted)
        val state = BrowseHomeState(
            installed = listOf(locked, partly, empty),
            inLibrary = libraryCounts(
                all = listOf(alpha to 2L, beta to 1L, gamma to 5L),
                shown = listOf(gamma to 3L),
            ),
            remembered = mapOf(
                "ext.locked" to setOf(1L, 20L),
                "ext.partly" to setOf(2L, 3L),
                "ext.empty" to setOf(20L),
            ),
        )
        state.disabled.associate { it.extension.name to it.inLibrary } shouldBe
            mapOf("Locked" to null, "Partly" to 3, "Empty" to 0)
        removableUnused(state.disabled) shouldBe listOf(empty)
        // Its sheet then asks before uninstalling
        state.sheetModel(SheetTarget.Package("ext.locked"))!!.inLibrary shouldBe null
    }

    @Test
    fun `store offers leave out installed, hidden stores, disallowed warnings and other languages`() {
        val other = store("other")
        val offers = listOf(
            listing("ext.alpha", "Alpha", "en", "en"),
            listing("ext.new", "New", "en", "en"),
            listing("ext.french", "French", "fr", "fr"),
            listing("ext.omni", "Omni", MULTI, "en", "ja"),
            listing("ext.hidden", "Hidden", "en", "en", store = other),
            listing("ext.nsfw", "Nsfw", "en", "en", warning = ContentWarning.NSFW),
            listing("ext.everyone", "Everyone", MULTI, MULTI),
        )
        val shown = storeOffers(offers, setOf("ext.alpha"), setOf(other.indexUrl)) {
            it.contentWarning == ContentWarning.SAFE
        }
        shown.map { it.name } shouldBe listOf("Everyone", "French", "New", "Omni")
        offersIn(shown, setOf("en", "ja")).map { it.name } shouldBe listOf("New", "Omni")
        val all = storeOffers(offers, emptySet(), emptySet()) { true }
        all.size shouldBe offers.size
        offersIn(all, setOf("en", MULTI)).map { it.name } shouldBe
            listOf("Alpha", "Everyone", "Hidden", "New", "Nsfw", "Omni")
        offersIn(all, null) shouldBe all
    }

    @Test
    fun `search counts the matches in left out stores and other languages, and adds those asked for at the end`() {
        val other = store("other")
        val here = listing("pkg.here", "Aa", "en", "en")
        val foreign = listing("pkg.foreign", "Ab", "ja", "ja")
        val left = listing("pkg.left", "Ac", "en", "en", store = other)
        val both = listing("pkg.both", "Ad", "ja", "ja", store = other)
        fun found(
            matches: List<Extension.Available>,
            languages: Set<String>? = setOf("en"),
            stores: Boolean = false,
            others: Boolean = false,
        ) = storeMatches(matches, languages, setOf(other.indexUrl), stores, others)

        val all = listOf(both, left, foreign, here)
        found(all) shouldBe StoreMatches(listOf(here), inOtherStores = 1, inOtherLanguages = 2)
        found(all, stores = true) shouldBe StoreMatches(listOf(here, left), 0, 2)
        found(all, others = true) shouldBe StoreMatches(listOf(here, both, foreign), 1, 0)
        found(all, stores = true, others = true) shouldBe StoreMatches(listOf(here, left, both, foreign), 0, 0)
        found(all, languages = null) shouldBe StoreMatches(listOf(foreign, here), 2, 0)
        // Nothing where it is looked for
        found(listOf(left)) shouldBe StoreMatches(emptyList(), 1, 0)
        found(listOf(both)) shouldBe StoreMatches(emptyList(), 0, 1)
    }

    @Test
    fun `Get sources leaves 18+ out until asked, and says when there were any, mixed untouched`() {
        val safe = listing("ext.safe", "Safe", "en", "en")
        val mixed = listing("ext.mixed", "Mixed", "en", "en", warning = ContentWarning.MIXED)
        val adult = listing("ext.adult", "Adult", "en", "en", warning = ContentWarning.NSFW)
        browsableOffers(listOf(adult, mixed, safe), showAdult = false) shouldBe (listOf(mixed, safe) to true)
        browsableOffers(listOf(adult, mixed, safe), showAdult = true) shouldBe (listOf(adult, mixed, safe) to true)
        browsableOffers(listOf(mixed, safe), showAdult = false) shouldBe (listOf(mixed, safe) to false)
        // 18+ disallowed in Settings: the offers come without them, so there is no chip either
        val allowed = storeOffers(listOf(adult, mixed, safe), emptySet(), emptySet()) {
            it.contentWarning != ContentWarning.NSFW
        }
        browsableOffers(allowed, showAdult = true) shouldBe (listOf(mixed, safe) to false)
    }

    @Test
    fun `offers are sectioned under the first language they cover, once each`() {
        val omni = listing("ext.omni", "Omni", MULTI, "ja", "en")
        val en = listing("ext.en", "En", "en", "en")
        val ja = listing("ext.ja", "Ja", "ja", "ja")
        offerSections(listOf(omni, en, ja), listOf("en", "ja")) shouldBe listOf(
            "en" to listOf(omni, en),
            "ja" to listOf(ja),
        )
    }

    @Test
    fun `addable languages leave out the chips, put the device's first, then the most offered`() {
        val langs = listOf("es-419", "es-419", "es", "fr", "fr", "fr", "en", "ja", "other", "")
        addableLanguages(langs, shown = setOf("en"), systemLanguages = listOf("es-ES", "en-US")) shouldBe listOf(
            LanguageOption("es-419", 2),
            LanguageOption("es", 1),
            LanguageOption("fr", 3),
            LanguageOption("ja", 1),
        )
    }

    @Test
    fun `language search ignores case and accents and matches any name`() {
        matchesLanguage("espanol", "Español (Latinoamérica)", "Spanish (Latin America)", "es-419") shouldBe true
        matchesLanguage("LATIN", "Español (Latinoamérica)", "Spanish (Latin America)", "es-419") shouldBe true
        matchesLanguage("es-4", "Español (Latinoamérica)", "Spanish (Latin America)", "es-419") shouldBe true
        matchesLanguage("fran", "Español", "Spanish", "es") shouldBe false
        matchesLanguage(" ", "Español") shouldBe true
    }

    @Test
    fun `a query starting a source name ignores case and accents, and only matches a name's start`() {
        val names = sequenceOf("Señorío Comics", "Comic Plus")
        startsAName("senorio", names) shouldBe true
        startsAName("  COMIC p", names) shouldBe true
        startsAName("plus", names) shouldBe false
        startsAName("solo leveling", names) shouldBe false
        startsAName(" ", names) shouldBe false
        // Marks that make another letter count
        startsAName("\u30AB", sequenceOf("\u30AC\u30FC\u30EB")) shouldBe false
    }

    @Test
    fun `search matches put pinned sources first, in pin order, the rest as ranked`() {
        val entries = group().flatMap { it.entries }
        pinnedFirst(entries, pinned = listOf(3L, 11L)).map { it.key } shouldBe
            listOf("source-3", "extension-ext.omni", "source-1", "source-2", "source-20", "source-0")
    }

    private fun loaded(pkg: String, name: String, vararg ids: Long) = Extension.Loaded(
        name = name,
        pkgName = pkg,
        versionName = "1.6.2",
        versionCode = 2,
        libVersion = 1.6,
        lang = "en",
        contentWarning = ContentWarning.SAFE,
        isShared = true,
        signatures = listOf("main"),
        pkgFactory = null,
        sources = ids.map { id -> mockk<eu.kanade.tachiyomi.source.Source> { every { this@mockk.id } returns id } },
    )

    @Test
    fun `every source finds its row, a multi-language one opening that source first`() {
        val entryOf = entriesBySource(group())
        entryOf.getValue(1L) shouldBe SourceEntry.Single(alpha, "ext.alpha")
        entryOf.getValue(11L).startingWith(11L).sources.map { it.id } shouldBe listOf(11L, 10L, 12L)
        entryOf.getValue(0L) shouldBe SourceEntry.Single(local, null)
    }

    @Test
    fun `a sheet counts library series only from sources it knows, and follows a trusted extension`() {
        val untrusted = Extension.NotLoaded.Reason.Untrusted("h", isObsolete = false)
        val seen = notLoaded("ext.seen", "Seen", untrusted)
        val unseen = notLoaded("ext.unseen", "Unseen", untrusted)
        val base = BrowseHomeState(
            entryOf = entriesBySource(group()),
            installed = listOf(seen, unseen),
            inLibrary = mapOf(30L to 2, 31L to 0, 10L to 1),
            remembered = mapOf("ext.seen" to setOf(30L, 31L)),
        )
        base.sheetModel(SheetTarget.Package("ext.seen"))!!.let {
            it.disabled shouldBe DisabledReason.OutsideStores
            it.inLibrary shouldBe 2
            it.libraryIds shouldBe listOf(30L)
        }
        base.sheetModel(SheetTarget.Package("ext.unseen"))!!.inLibrary shouldBe null
        base.sheetModel(SheetTarget.Package("ext.gone")) shouldBe null

        // Trusted: loaded before its sources are registered, then its sources' sheet
        val omni = loaded("ext.omni", "Omni", 10L, 11L, 12L)
        val trusted = base.copy(loaded = mapOf("ext.omni" to omni), installed = listOf(omni))
        trusted.copy(entryOf = emptyMap()).sheetModel(SheetTarget.Package("ext.omni"))!!.let {
            it.entry shouldBe null
            it.extension shouldBe omni
            it.disabled shouldBe null
        }
        trusted.sheetModel(SheetTarget.Package("ext.omni"))!!.let {
            it.first shouldBe omniEn
            it.inLibrary shouldBe 1
        }
        trusted.sheetModel(SheetTarget.Entry(12L))!!.first shouldBe omniEs
    }

    @Test
    fun `a loaded extension without sources gets a row in Other that opens its sheet, with update and uninstall`() {
        val empty = loaded("ext.empty", "Empty").copy(lang = "", hasUpdate = true)
        val row = SourceEntry.NoSources("ext.empty", "Empty")
        val sourceless = sourcelessEntries(listOf(empty), extensionOf)
        sourceless shouldBe listOf(row)
        groupSources(sources, extensionOf, setOf("en"), emptySet(), null, order, sourceless).last().let {
            it.language shouldBe OTHER
            it.entries shouldBe listOf(row, SourceEntry.Single(local, null))
        }
        groupSources(sources, extensionOf, setOf("en", "ja"), emptySet(), "ja", order, sourceless)
            .single { it.language == OTHER }.entries shouldBe listOf(row, SourceEntry.Single(local, null))

        val state = BrowseHomeState(
            entryOf = entriesBySource(group()),
            loaded = mapOf("ext.empty" to empty),
            installed = listOf(empty),
            sourceless = sourceless,
        )
        rankByName("emp", state.entries, state::searchNames) shouldBe listOf(row)
        pinnedFirst(state.entries, pinned = listOf(3L)).first().key shouldBe "source-3"
        state.disabled shouldBe emptyList()
        state.sheetModel(SheetTarget.Package("ext.empty"))!!.let {
            it.entry shouldBe null
            it.first shouldBe null
            it.extension shouldBe empty
            it.disabled shouldBe null
            it.inLibrary shouldBe 0
            state.needsUpdate(it.extension) shouldBe true
        }
    }

    @Test
    fun `an extension whose source ids another one has gets its own row and sheet`() {
        val omni = loaded("ext.omni", "Omni", 10L, 11L, 12L)
        val twin = loaded("ext.twin", "Omni (app)", 10L)
        val partial = loaded("ext.partial", "Partial", 11L, 20L)
        val owners = extensionOf + (20L to ("ext.partial" to "Partial"))
        val row = SourceEntry.NoSources("ext.twin", "Omni (app)", sameAs = "Omni")
        val sourceless = sourcelessEntries(listOf(omni, twin, partial), owners)
        sourceless shouldBe listOf(row)

        val state = BrowseHomeState(
            entryOf = entriesBySource(group()),
            loaded = listOf(omni, twin).associateBy { it.pkgName },
            installed = listOf(omni, twin),
            sourceless = sourceless,
            inLibrary = mapOf(10L to 3),
        )
        rankByName("omni (app)", state.entries, state::searchNames) shouldBe listOf(row)
        state.sheetModel(SheetTarget.Package("ext.twin"))!!.let {
            it.name shouldBe "Omni (app)"
            it.entry shouldBe null
            it.extension shouldBe twin
            it.inLibrary shouldBe 0
        }
        state.sheetModel(SheetTarget.Entry(10L))!!.let {
            it.extension shouldBe omni
            it.inLibrary shouldBe 3
        }
    }

    @Test
    fun `the updates are those the user has to start, whether or not the list has their sources`() {
        fun updatable(pkg: String, name: String, vararg ids: Long) = loaded(pkg, name, *ids).copy(hasUpdate = true)
        val broken = notLoaded("ext.broken", "Broken", Extension.NotLoaded.Reason.UnsupportedLibVersion)
        val state = BrowseHomeState(
            installed = listOf(
                updatable("ext.omni", "Omni", 10L, 11L, 12L),
                updatable("ext.empty", "empty"),
                broken.copy(hasUpdate = true),
                broken.copy(pkgName = "ext.current"),
                updatable("ext.itself", "Itself"),
                updatable("ext.running", "Running"),
                loaded("ext.alpha", "Alpha", 1L),
            ),
            entryOf = entriesBySource(group()),
            enabledLanguages = setOf("ja"),
            hiddenSources = setOf(10L, 11L, 12L),
            updatingThemselves = setOf("ext.itself"),
            autoUpdating = setOf("ext.running"),
        )
        state.updates.map { it.name } shouldBe listOf("Broken", "empty", "Omni")
        // Where the user has started it, it stays until it is through
        val running = state.copy(steps = mapOf("ext.itself" to InstallStep.Pending, "ext.omni" to InstallStep.Error))
        running.updates.map { it.name } shouldBe listOf("Broken", "empty", "Itself", "Omni")
        running.updates.filter(running::needsUpdate).map { it.name } shouldBe listOf("Broken", "empty", "Omni")
    }

    @Test
    fun `an extension with an update has one row, also with several in the list or none`() {
        val omni = loaded("ext.omni", "Omni", 10L, 11L, 12L)
        val twins = loaded("ext.twins", "Twins", 1L, 2L)
        val owners = extensionOf + listOf(1L, 2L).associateWith { "ext.twins" to "Twins" }
        val entries = groupSources(sources, owners, setOf("en", "ja"), emptySet(), null, order)
        val state = BrowseHomeState(entryOf = entriesBySource(entries))
        state.updateEntry(omni).key shouldBe "extension-ext.omni"
        state.updateEntry(twins) shouldBe SourceEntry.Multi("ext.twins", "Twins", listOf(alpha, beta))
        state.updateEntry(loaded("ext.gamma", "Gamma", 3L)) shouldBe SourceEntry.Single(gamma, "ext.gamma")
        val broken = notLoaded("ext.broken", "Broken", Extension.NotLoaded.Reason.UnsupportedLibVersion)
        state.updateEntry(broken) shouldBe SourceEntry.NoSources("ext.broken", "Broken")
    }

    @Test
    fun `the list is of the state it comes with, whatever chip is picked by then`() {
        val state = BrowseHomeState(
            sources = sources,
            extensionOf = extensionOf,
            languageOrder = order,
            entryOf = entriesBySource(group()),
            enabledLanguages = setOf("en", "ja"),
            hiddenSources = setOf(2L),
            browsableOffers = listOf(listing("a", "A", "en", "en"), listing("b", "B", "fr", "fr")),
        )
        state.list.groups.map { it.language } shouldBe
            groupSources(sources, extensionOf, setOf("en", "ja"), setOf(2L), null, order).map { it.language }
        state.list.hidden.map { it.name } shouldBe listOf("beta")
        state.list.offers shouldBe 1

        val japanese = state.copy(chosen = "ja")
        japanese.list.groups.first().entries.map { it.name } shouldBe listOf("Gamma")
        state.selected shouldBe null
        // Turned off, or no updates left: all again
        japanese.copy(enabledLanguages = setOf("en"), languageOrder = listOf("en")).selected shouldBe null
        state.copy(chosen = UPDATES).list.updates shouldBe null
        val updatable = loaded("ext.gamma", "Gamma", 3L).copy(hasUpdate = true)
        state.copy(chosen = UPDATES, installed = listOf(updatable)).list.updates!!.map { it.second } shouldBe
            listOf(SourceEntry.Single(gamma, "ext.gamma"))
    }

    @Test
    fun `a search says what it is of, and has everything from one state`() {
        val state = BrowseHomeState(
            sources = sources,
            extensionOf = extensionOf,
            entryOf = entriesBySource(group()),
            enabledLanguages = setOf("en"),
            pinned = listOf(gamma),
            allOffers = listOf(listing("a", "Gamma Two", "en", "en"), listing("b", "Other", "fr", "fr")),
            offers = listOf(listing("a", "Gamma Two", "en", "en")),
        )
        val found = BrowseFound.of("gam", state) { storeMatches(it, setOf("ja"), emptySet(), false, false) }
        found.query shouldBe "gam"
        found.yours.map { it.name } shouldBe listOf("Gamma")
        found.isInStores shouldBe true
        found.stores.shown shouldBe emptyList()
        found.stores.inOtherLanguages shouldBe 1
        BrowseFound.of("nothing", state) { storeMatches(it, null, emptySet(), false, false) }.isInStores shouldBe false
        state.isNamedBy("gamma t") shouldBe true
        state.isNamedBy("two") shouldBe false
    }

    @Test
    fun `sheet targets survive saving`() {
        listOf(SheetTarget.Entry(12L), SheetTarget.Package("ext.a"), null).forEach {
            SheetTarget.restore(SheetTarget.save(it)) shouldBe it
        }
    }
}
