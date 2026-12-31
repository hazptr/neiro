package neiro.details

import androidx.compose.runtime.Immutable
import neiro.preview.languageName
import java.text.Collator
import java.util.Locale

/** A language to pick, the [tag] of none being empty; [note]: what it calls itself, or that the source has it. */
@Immutable
internal data class EditLanguage(val tag: String, val name: String, val note: String?) {

    fun has(text: String): Boolean =
        text.isBlank() || "$name ${note.orEmpty()}".contains(text.trim(), ignoreCase = true)

    companion object {
        /** Those a source tells apart beside the plain ones. */
        private val REGIONS = listOf("es-419", "pt-BR", "zh-Hans", "zh-Hant")

        /** All there are and [others], by name in [locale]. */
        fun all(locale: Locale, others: List<String>): List<EditLanguage> {
            val byName = Collator.getInstance(locale)
            return (Locale.getISOLanguages().toList() + REGIONS + others.filter(String::isNotEmpty)).distinct()
                .map { tag ->
                    EditLanguage(tag, languageName(tag, locale), languageName(tag, Locale.forLanguageTag(tag)))
                }
                // One without a name has nothing to be found by
                .filter { it.name != it.tag || it.tag in others }
                .map { if (it.note == it.name || it.note == it.tag) it.copy(note = null) else it }
                .sortedWith { one, other -> byName.compare(one.name, other.name) }
        }

        /** Those someone has first, [voices] saying who, then none and the one [shown], then the others of [all]. */
        fun rows(
            all: List<EditLanguage>,
            voices: Map<String, String>,
            shown: String,
            none: String,
        ): List<EditLanguage> {
            val (its, others) = all.partition { it.tag in voices }
            val (picked, rest) = others.partition { it.tag == shown }
            val had = its.associateBy { it.tag }
            return voices.mapNotNull { (tag, who) -> had[tag]?.copy(note = who) } +
                EditLanguage("", none, null) + picked + rest
        }
    }
}
