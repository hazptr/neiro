package neiro.library

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import eu.kanade.presentation.category.visualName
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.CheckboxState
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR

/** "6 in Romance": where [count] series were put, the [categories] ticked, by id [into]. */
suspend fun sayMoved(
    bar: SnackbarHostState,
    context: Context,
    count: Int,
    categories: List<CheckboxState<Category>>,
    into: List<Long>,
) {
    val names = categories.map { it.value }.filter { it.id in into }.joinToString { it.visualName(context) }
    if (names.isEmpty()) return
    bar.currentSnackbarData?.dismiss()
    val _ = bar.showSnackbar(context.stringResource(MR.strings.neiro_library_moved, count, names))
}
