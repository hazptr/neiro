package neiro.release

import tachiyomi.data.release.GithubRelease

/** Neiro Next's releases, among all of the repository's. */
internal object NextReleases {
    /** GitHub's `releases/latest` leaves prereleases out, so Next reads the list. */
    fun url(repository: String) = "https://api.github.com/repos/$repository/releases?per_page=50"

    fun latest(releases: List<GithubRelease>): GithubRelease? = releases
        .mapNotNull { release -> number(release.version)?.let { it to release } }
        .maxByOrNull { (number, _) -> number }
        ?.second

    private fun number(tag: String): Int? =
        if (tag.startsWith(PREFIX)) tag.removePrefix(PREFIX).toIntOrNull() else null

    private const val PREFIX = "next-"
}
