package neiro.preview

import tachiyomi.domain.manga.model.Manga

/** Other titles: trimmed, each once whatever its case, without the series' own title. */
val Manga.shownAltTitles: List<String>
    get() = altTitles.map(String::trim).filter(String::isNotEmpty)
        .distinctBy(String::lowercase)
        .filterNot { it.equals(title, ignoreCase = true) }
