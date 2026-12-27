package neiro.browse

import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.source.model.Source
import tachiyomi.domain.source.repository.SourceRepository

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseLanguagesTest {

    private val enabled = spyk(InMemoryPreference("source_languages", setOf("en", "all"), setOf("en")))
    private val before = InMemoryPreference<Set<String>>(BEFORE, null, emptySet())
    private val installed = MutableStateFlow(listOf(source("en"), source("ja")))
    private val stores = MutableStateFlow(emptyList<Extension.Available>())

    private val languages = BrowseLanguages(
        mockk<PreferenceStore> { every { getStringSet(BEFORE, any()) } returns before },
        mockk<SourcePreferences> { every { enabledLanguages } returns enabled },
        lazyOf(mockk<SourceRepository> { every { getSources() } returns installed }),
        lazyOf(mockk<ExtensionManager> { every { availableExtensionsFlow } returns stores }),
    )

    private fun source(language: String) = Source(language.hashCode().toLong(), language, language, true, false)

    private fun offer(vararg codes: String, own: String = "en") = mockk<Extension.Available> {
        every { lang } returns own
        every { sources } returns codes.map { Extension.Available.Source(1, it, it, "") }
    }

    private fun running(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { languages.keepAll() }
        block()
    }

    @Test
    fun `all on enables every code and off brings exactly those from before back`() = running {
        stores.value = listOf(offer("de", "fr"), offer(own = "ko"))
        enabled.get() shouldBe setOf("en", "all")
        languages.setAll(true)
        enabled.get() shouldBe setOf("en", "all", "ja", "de", "fr", "ko")
        languages.changes().first() shouldBe BrowseLanguages.Read(enabled.get(), setOf("en", "all"))
        languages.setAll(false)
        enabled.get() shouldBe setOf("en", "all")
        languages.changes().first() shouldBe BrowseLanguages.Read(setOf("en", "all"), null)
    }

    @Test
    fun `none chosen before is on too, and none come back`() = running {
        enabled.set(emptySet())
        languages.setAll(true)
        languages.changes().first().before shouldBe emptySet()
        enabled.get() shouldBe setOf("en", "ja")
        languages.setAll(false)
        enabled.get() shouldBe emptySet()
    }

    @Test
    fun `a second tap changes nothing`() = running {
        languages.setAll(true)
        languages.setAll(true)
        before.get() shouldBe setOf("en", "all")
        // One on a language that was still shown
        languages.toggle("en")
        ("en" in enabled.get()) shouldBe true
        languages.setAll(false)
        languages.setAll(false)
        enabled.get() shouldBe setOf("en", "all")
        languages.toggle("en")
        enabled.get() shouldBe setOf("all")
    }

    @Test
    fun `a new language is on while all are, and only then`() = running {
        languages.setAll(true)
        stores.value = listOf(offer("de"))
        ("de" in enabled.get()) shouldBe true
        installed.value += source("pl")
        ("pl" in enabled.get()) shouldBe true
        // Gone again, none is taken out
        stores.value = emptyList()
        ("de" in enabled.get()) shouldBe true
        languages.setAll(false)
        stores.value = listOf(offer("it"))
        enabled.get() shouldBe setOf("en", "all")
    }

    @Test
    fun `new lists without a new language write nothing`() = running {
        languages.setAll(true)
        repeat(3) { stores.value = List(it + 1) { offer("ja") } }
        verify(exactly = 1) { enabled.set(any()) }
    }

    @Test
    fun `Mihon's own changes are filled up while all are on`() = running {
        languages.setAll(true)
        enabled.set(setOf("en"))
        enabled.get() shouldBe setOf("en", "ja")
    }

    @Test
    fun `a backup with only languages turns all off, one with both turns it on`() = running {
        languages.setAll(true)
        restore("source_languages" to setOf("fr"))
        enabled.get() shouldBe setOf("fr")
        languages.changes().first().before shouldBe null

        restore(BEFORE to setOf("de"), "source_languages" to setOf("de", "it"))
        enabled.get() shouldBe setOf("de", "it", "en", "ja")
        languages.setAll(false)
        enabled.get() shouldBe setOf("de")
    }

    @Test
    fun `a backup without languages leaves them`() = running {
        languages.setAll(true)
        restore("other" to setOf("a"))
        languages.changes().first().before shouldBe setOf("en", "all")
    }

    /** As Mihon's restorer does, one after the other. */
    private fun restore(vararg settings: Pair<String, Set<String>>) {
        languages.onRestore(settings.map { (key, value) -> BackupPreference(key, StringSetPreferenceValue(value)) })
        settings.forEach { (key, value) ->
            when (key) {
                BEFORE -> before.set(value)
                "source_languages" -> enabled.set(value)
            }
        }
    }

    private companion object {
        const val BEFORE = "pref_neiro_browse_languages_before_all"
    }
}
