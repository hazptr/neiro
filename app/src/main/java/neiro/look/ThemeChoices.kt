package neiro.look

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.presentation.theme.themeColorScheme
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.isDynamicColorAvailable
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The app's theme, and whether it is light or dark; each pick goes to the [LookDraft]. */
@Composable
internal fun ThemeChoices(modifier: Modifier = Modifier) {
    Column(modifier) {
        ThemeRow()
        ModeRow()
    }
}

/** The themes as swatches in the look, the name of the one picked over them. */
@Composable
internal fun ThemeRow() {
    val look = LocalLook.current
    val theme = pickedTheme()
    // Before any is picked, a look with colours of its own is in those
    val picked = if (look != Look.MATERIAL && isOwnTheme(theme)) AppTheme.DEFAULT else theme
    val themes = remember {
        AppTheme.entries.filter {
            it.titleRes != null && (it != AppTheme.MONET || DeviceUtil.isDynamicColorAvailable)
        }
    }
    val parts = appLook
    val cell = parts.swatch.width.coerceAtLeast(40.dp) + 8.dp
    Column {
        val style = MaterialTheme.typography.titleMedium
        Text(
            text = stringResource(picked.titleRes ?: MR.strings.label_default),
            // The swatch says it
            modifier = Modifier
                .padding(start = parts.margin, end = parts.margin, top = 10.dp, bottom = 4.dp)
                .clearAndSetSemantics {},
            color = lookColors.ink,
            style = style,
            maxLines = 1,
            autoSize = titleSize(style),
        )
        Picks(
            label = MR.strings.pref_app_theme,
            all = themes,
            picked = picked,
            title = { it.titleRes!! },
            onPick = { pick -> LookDraft.change { it.copy(theme = pick) } },
            size = parts.swatch,
            markOf = { parts.swatchMark(it) },
            foot = parts.swatchFoot,
            side = parts.margin - (cell - parts.swatch.width) / 2,
            cell = cell,
        ) { Swatch(it, look) }
    }
}

/** The accent and the ground of [theme] in this [look]. */
@Composable
private fun Swatch(theme: AppTheme, look: Look) {
    val context = LocalContext.current
    val isDark = LookDraft.current.isDark()
    val isBlack = pickedBlack()
    val colors = remember(context, theme, look, isDark, isBlack) {
        look.colorsOver(
            theme = themeColorScheme(context, theme, isDark, isBlack),
            defaultTheme = theme == AppTheme.DEFAULT,
            dark = isDark,
            black = isBlack,
        )
    }
    val shape = appLook.swatchShape
    Spacer(
        Modifier
            .size(appLook.swatch)
            .clip(shape)
            .drawWithCache {
                val isMirrored = layoutDirection == LayoutDirection.Rtl
                fun x(share: Float) = size.width * if (isMirrored) 1 - share else share
                val accent = Path().apply {
                    moveTo(x(0f), 0f)
                    lineTo(x(0.65f), 0f)
                    lineTo(x(0.35f), size.height)
                    lineTo(x(0f), size.height)
                    close()
                }
                onDrawBehind {
                    drawRect(colors.bg)
                    drawPath(accent, colors.accent)
                }
            }
            .border(1.dp, lookColors.rule, shape),
    )
}

/** Light, dark, or as the phone. */
@Composable
internal fun ModeRow(modifier: Modifier = Modifier) {
    val picked = pickedMode()
    val pick = { mode: ThemeMode -> LookDraft.change { it.copy(mode = mode) } }
    val row = modifier
        .fillMaxWidth()
        .padding(horizontal = appLook.margin, vertical = 4.dp)
        .selectableGroup()
    val labels = MODES.map { stringResource(it.second) }
    val at = MODES.indexOfFirst { it.first == picked }
    if (lookSegments(labels, at, row) { pick(MODES[it].first) }) return
    SingleChoiceSegmentedButtonRow(row) {
        labels.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == at,
                onClick = { pick(MODES[index].first) },
                shape = SegmentedButtonDefaults.itemShape(index, labels.size),
            ) { Text(label, maxLines = 1, autoSize = wholeWords()) }
        }
    }
}

private val MODES = listOf(
    ThemeMode.SYSTEM to MR.strings.theme_system,
    ThemeMode.LIGHT to MR.strings.theme_light,
    ThemeMode.DARK to MR.strings.theme_dark,
)
