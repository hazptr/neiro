package neiro.more

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.more.LogoHeader
import eu.kanade.presentation.more.settings.LocalPreferenceMinHeight
import tachiyomi.presentation.core.components.material.Scaffold

/** The More tab, its rows as high as they can be with all of them on the screen. */
@Composable
fun FittedScaffold(content: @Composable (PaddingValues) -> Unit) = Scaffold { contentPadding ->
    BoxWithConstraints {
        val fit = fitMore(maxHeight - contentPadding.calculateTopPadding() - contentPadding.calculateBottomPadding())
        CompositionLocalProvider(
            LocalPreferenceMinHeight provides fit.row,
            LocalRowPadding provides (fit.row - TITLE) / 2,
            LocalLogoPadding provides fit.logoPadding,
        ) { content(contentPadding) }
    }
}

/** The logo, where the rows leave room for it. */
@Composable
fun FittedLogo() {
    LocalLogoPadding.current?.let { LogoHeader(PaddingValues(vertical = it)) }
}

/** The padding over and under a row's words: its [own], or less where the rows have to fit. */
@Composable
fun rowPadding(own: Dp): Dp = minOf(own, LocalRowPadding.current)

/** @property logoPadding null without the logo. */
internal data class MoreFit(val row: Dp, val logoPadding: Dp?)

internal fun fitMore(room: Dp): MoreFit {
    val rows = room - BESIDES
    val logo = LOGO + LOW * 2
    val hasLogo = rows - logo >= LOWEST * ROWS
    val row = ((if (hasLogo) rows - logo else rows) / ROWS).coerceIn(LOWEST, HIGHEST)
    return MoreFit(row, if (hasLogo) ((rows - row * ROWS - LOGO) / 2).coerceAtMost(HIGH) else null)
}

private val LocalRowPadding = compositionLocalOf { Dp.Infinity }
private val LocalLogoPadding = compositionLocalOf<Dp?> { null }

private const val ROWS = 11
private val LOWEST = 48.dp
private val HIGHEST = 56.dp
private val TITLE = 24.dp

private val LOGO = 64.dp
private val LOW = 12.dp
private val HIGH = 32.dp

/** Four rows' second lines and the dividers. */
private val BESIDES = 104.dp
