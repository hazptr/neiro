package neiro.browse

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import eu.kanade.presentation.browse.components.ExtensionIcon
import eu.kanade.presentation.browse.components.ExtensionPill
import eu.kanade.presentation.browse.components.SourceIcon
import eu.kanade.presentation.browse.components.label
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.coil.InstalledExtensionIcon
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.domain.extension.model.ContentWarning
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.MusicNote
import neiro.extension.StoreLabel
import neiro.look.LookChip
import neiro.look.appLook
import neiro.look.lookMargin
import neiro.look.lookTag
import neiro.ui.AudioBadgeBox
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import androidx.compose.ui.res.painterResource as androidPainterResource

/** A section title in the list, with an optional trailing part (a label or a menu). */
@Composable
internal fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val own = neiro.look.lookListHeading()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = lookMargin(MaterialTheme.padding.medium), end = MaterialTheme.padding.small)
            .padding(top = MaterialTheme.padding.medium, bottom = MaterialTheme.padding.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = own ?: MaterialTheme.typography.labelLarge,
            color = own?.color ?: MaterialTheme.colorScheme.primary,
        )
        trailing()
    }
}

/** A muted trailing label of a [SectionHeader]. */
@Composable
internal fun HeaderNote(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(end = MaterialTheme.padding.small),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One list row: an icon, a title and a second line, and what goes at its end. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BrowseListRow(
    title: AnnotatedString,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
    subtitle: @Composable () -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = lookMargin(MaterialTheme.padding.medium), vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) { icon() }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            subtitle()
        }
        trailing()
    }
}

/** The extension's 18+ or Mixed tag; nothing for safe ones. */
@Composable
internal fun ContentWarningPill(warning: ContentWarning, modifier: Modifier = Modifier) {
    val label = warning.label ?: return
    ExtensionPill(text = stringResource(label.title), modifier = modifier, color = label.color)
}

@Composable
internal fun SubtitleText(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

/** [text] with every occurrence of [query] stressed, for search results. */
@Composable
internal fun highlighted(text: String, query: String?): AnnotatedString {
    val color = MaterialTheme.colorScheme.primary
    return remember(text, query, color) {
        val q = query?.trim().orEmpty()
        buildAnnotatedString {
            if (q.isEmpty()) {
                append(text)
                return@buildAnnotatedString
            }
            var start = 0
            while (true) {
                val index = text.indexOf(q, start, ignoreCase = true)
                if (index < 0) break
                append(text.substring(start, index))
                withStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold)) {
                    append(text.substring(index, index + q.length))
                }
                start = index + q.length
            }
            append(text.substring(start))
        }
    }
}

/** A source's icon with the music badge when its extension has music and an update dot when one waits. */
@Composable
internal fun SourceRowIcon(
    source: Source,
    extension: Extension.Installed?,
    step: InstallStep,
    showUpdate: Boolean,
    size: Dp = 40.dp,
) {
    ProgressRing(step, size) { modifier ->
        Box(modifier) {
            if (extension?.hasAudio == true) {
                AudioBadgeBox(Modifier.size(size)) { SourceIcon(source = source, modifier = Modifier.size(size)) }
            } else {
                SourceIcon(source = source, modifier = Modifier.size(size))
            }
            if (showUpdate) UpdateDot(Modifier.align(Alignment.TopEnd))
        }
    }
}

/** An extension's row icon, for one without a source to show: its own icon, install progress and update dot. */
@Composable
internal fun ExtensionRowIcon(
    extension: Extension.Installed,
    step: InstallStep,
    showUpdate: Boolean,
    size: Dp = 40.dp,
) {
    ProgressRing(step, size) { modifier ->
        Box(modifier) {
            InstalledIcon(extension, size = size)
            if (showUpdate) UpdateDot(Modifier.align(Alignment.TopEnd))
        }
    }
}

/** An installed extension's own icon, also for one that isn't loaded. */
@Composable
internal fun InstalledIcon(extension: Extension.Installed, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    if (extension is Extension.Loaded) {
        ExtensionIcon(extension = extension, modifier = modifier.size(size), showAudio = false)
        return
    }
    val context = LocalContext.current
    val fallback = androidPainterResource(R.mipmap.ic_default_source)
    AsyncImage(
        model = remember(extension.pkgName, extension.versionCode) {
            InstalledExtensionIcon(
                extension.pkgName,
                extension.versionCode,
                context.resources.displayMetrics.densityDpi,
            )
        },
        contentDescription = null,
        placeholder = fallback,
        error = fallback,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size / 5)),
    )
}

@Composable
internal fun UpdateDot(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(10.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape),
    )
}

/** Mihon's install progress: a ring around the icon, which shrinks inside it. */
@Composable
internal fun ProgressRing(step: InstallStep, size: Dp = 40.dp, icon: @Composable (Modifier) -> Unit) {
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        val idle = step.isCompleted()
        if (!idle) CircularProgressIndicator(modifier = Modifier.size(size), strokeWidth = 2.dp)
        val inset by animateDpAsState(targetValue = if (idle) 0.dp else 8.dp, label = "iconInset")
        icon(Modifier.padding(inset))
    }
}

/** A tonal button at a row's end: Install, Update, Retry. */
@Composable
internal fun RowButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = MaterialTheme.padding.medium),
    ) {
        Text(text = text)
    }
}

/** Small language codes under a multi-language row: the first few, "+N" for the rest. */
@Composable
internal fun LanguageCodes(
    languages: List<String>,
    highlighted: String?,
    onClick: (String) -> Unit,
    onMore: () -> Unit,
    shown: Int = 3,
) {
    Row(
        modifier = Modifier.padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        languages.take(shown).forEach { language ->
            CodeChip(
                text = languageCode(language),
                selected = language == highlighted,
                onClick = { onClick(language) },
            )
        }
        if (languages.size > shown) CodeChip(text = "+${languages.size - shown}", selected = false, onClick = onMore)
    }
}

@Composable
private fun CodeChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (lookTag(
            text,
            if (selected) colors.onSurface else colors.onSurfaceVariant,
            Modifier.clickable(onClick = onClick),
        )
    ) {
        return
    }
    // No Surface(onClick): its 48 dp touch target would space the codes apart and make the row tall
    Surface(
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(4.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            fontSize = 11.sp,
        )
    }
}

/** The short code of a source language: "EN", "PT-BR", "ZH-HANS". */
internal fun languageCode(language: String): String = language.uppercase()

/** A chip of the language row: plain, selected, or the warning chip. Long press is optional. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BrowseChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    warning: Boolean = false,
    leadingIcon: ImageVector? = null,
    onLongClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    count: Int? = null,
) {
    val look = LookChip(
        label = text,
        selected = selected,
        role = Role.Button,
        onClick = onClick,
        modifier = Modifier,
        enabled = true,
        icon = leadingIcon,
        dropdown = false,
        struckThrough = false,
        onLongClick = onLongClick,
        onLongClickLabel = null,
        contentDescription = contentDescription,
        count = count,
        warning = warning,
    )
    if (appLook.chip(look)) return
    val container = when {
        warning -> MaterialTheme.colorScheme.errorContainer
        selected -> MaterialTheme.colorScheme.secondaryContainer
        else -> Color.Transparent
    }
    val content = when {
        warning -> MaterialTheme.colorScheme.onErrorContainer
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(8.dp),
        color = container,
        contentColor = content,
        border = if (warning || selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (text.isNotEmpty()) Text(text = text, style = MaterialTheme.typography.labelLarge)
            if (count != null) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                )
            }
        }
    }
}

/** The store's icon and name, then [facts] (" · " between), and a note when the extension has music. */
@Composable
internal fun StoreLine(extension: Extension, facts: List<String>) {
    val store = when (extension) {
        is Extension.Available -> extension.store
        is Extension.Installed -> extension.store
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val text = (listOfNotNull(store?.name) + facts).joinToString(" · ")
        if (store != null) {
            StoreLabel(store) { SubtitleText(text) }
        } else {
            SubtitleText(text)
        }
        if (extension.hasAudio) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = MaterialSymbols.RoundedFilled.MusicNote,
                contentDescription = stringResource(MR.strings.extension_has_audio),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A language's name as Browse shows it: Mihon's, with "all" as Multi. */
@Composable
internal fun languageName(language: String): String {
    val context = LocalContext.current
    return remember(language) { LocaleHelper.getSourceDisplayName(language, context) }
}
