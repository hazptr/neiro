package neiro.network

import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Which page a Cloudflare check belongs to. */
object CloudflareChecks {

    /** The host of [source]'s site, null for one without. */
    fun siteOf(source: Source?): String? = (source as? HttpSource)?.getHomeUrl()?.toHttpUrlOrNull()?.host

    /** Whether a request to [host] is one of the site at [siteHost], which may have its API or images on a subdomain. */
    fun isOfSite(host: String, siteHost: String): Boolean {
        val site = siteHost.removePrefix("www.")
        return host == site || host.endsWith(".$site")
    }

    fun List<CloudflareChallenge>.of(sites: Collection<String>): List<CloudflareChallenge> =
        filter { check -> sites.any { isOfSite(check.host, it) } }
}
