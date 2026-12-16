package neiro.browse

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.authenticate
import mihon.core.metro.metroGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Inject
@SingleIn(AppScope::class)
class ContentRatingLimitPreferences(preferenceStore: PreferenceStore) {
    /** The highest content rating sources are told the user allows. */
    val limit = preferenceStore.getEnum("pref_neiro_content_rating_limit", SManga.ContentRating.Adults)
}

@ContributesTo(AppScope::class)
interface ContentRatingLimitGraph {
    val contentRatingLimitPreferences: ContentRatingLimitPreferences
}

/** The limit extensions read through `AppInfo.getMaxContentRating()`. */
object ContentRatingLimit {
    fun current(): SManga.ContentRating =
        Injekt.get<Application>().metroGraph<ContentRatingLimitGraph>().contentRatingLimitPreferences.limit.get()
}

/** The list on the Neiro settings screen. Raising the limit asks for the device lock, as Mihon's content warnings do. */
@Composable
fun contentRatingLimitPreference(): Preference.PreferenceItem.ListPreference<SManga.ContentRating> {
    val context = LocalContext.current
    val preference = remember { context.metroGraph<ContentRatingLimitGraph>().contentRatingLimitPreferences.limit }
    return Preference.PreferenceItem.ListPreference(
        preference = preference,
        entries = mapOf(
            SManga.ContentRating.Everyone to stringResource(MR.strings.preview_content_everyone),
            SManga.ContentRating.Teen to stringResource(MR.strings.preview_content_teen),
            SManga.ContentRating.Mature to stringResource(MR.strings.preview_content_mature),
            SManga.ContentRating.Adults to stringResource(MR.strings.preview_content_adults),
        ),
        title = stringResource(MR.strings.neiro_browse_content_rating_limit),
        onValueChanged = { newValue ->
            if (newValue > preference.get()) {
                (context as FragmentActivity).authenticate(
                    title = context.stringResource(MR.strings.neiro_browse_content_rating_limit),
                )
            } else {
                true
            }
        },
    )
}
