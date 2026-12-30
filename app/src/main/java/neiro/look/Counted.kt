package neiro.look

import android.content.Context
import dev.icerock.moko.resources.PluralsResource
import tachiyomi.core.common.i18n.pluralStringResource

/** [plural] with [count] as [grouped] writes it, a part of a result line; null for none. */
internal fun Context.counted(plural: PluralsResource, count: Int): String? =
    if (count > 0) pluralStringResource(plural, count, grouped(count)) else null
