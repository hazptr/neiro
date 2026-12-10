package neiro.preview

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import eu.kanade.tachiyomi.source.model.SManga
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DoNotDisturbOn
import mihon.icons.materialsymbols.rounded.EventUpcoming
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The statuses Mihon doesn't know: their icon, or null for the others. */
fun previewStatusIcon(status: Long): ImageVector? = when (status) {
    SManga.DROPPED.toLong() -> MaterialSymbols.Rounded.DoNotDisturbOn
    SManga.UPCOMING.toLong() -> MaterialSymbols.Rounded.EventUpcoming
    else -> null
}

/** The statuses Mihon doesn't know: their label, or null for the others. */
@Composable
fun previewStatusText(status: Long): String? = when (status) {
    SManga.DROPPED.toLong() -> stringResource(MR.strings.dropped)
    SManga.UPCOMING.toLong() -> stringResource(MR.strings.preview_status_upcoming)
    else -> null
}
