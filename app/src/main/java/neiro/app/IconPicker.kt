package neiro.app

import android.graphics.drawable.AdaptiveIconDrawable
import android.widget.ImageView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import kotlinx.coroutines.delay
import neiro.look.LookPreferences
import neiro.look.appLook
import neiro.look.lookMargin
import neiro.ui.SheetInset
import neiro.ui.TitledSheet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** The settings row, with the icon as it is. */
@Composable
internal fun iconPreference(onClick: () -> Unit) = Preference.PreferenceItem.TextPreference(
    title = stringResource(MR.strings.neiro_icon),
    widget = {
        val icon = pickedIcon()
        val name = "${stringResource(icon.mark.title)}, ${stringResource(icon.color.title)}"
        LauncherPicture(icon, 44.dp, Modifier.padding(start = 16.dp).semantics { contentDescription = name })
    },
    onClick = onClick,
)

/** Every tap counts at once. The home screen follows when the app is left ([LauncherIconSwitch]). */
@Composable
internal fun IconSheet(onDismissRequest: () -> Unit) {
    val preferences = IconPreferences.instance
    val icon = pickedIcon()
    val mark by remember { preferences.mark }.collectAsState()
    val look = appLook
    TitledSheet(stringResource(MR.strings.neiro_icon), onDismissRequest, fullHeight = true) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            LaunchPicture(icon, Modifier.padding(start = SheetInset, end = SheetInset, top = 14.dp, bottom = 10.dp))
            Picks(
                label = MR.strings.neiro_icon_marks,
                all = IconMark.entries,
                picked = icon.mark,
                title = { it.title },
                onPick = preferences.mark::set,
                size = DpSize(76.dp, 76.dp),
                markOf = { look.stripMark(it) },
                foot = look.stripFoot,
            ) { LauncherPicture(icon.copy(mark = it), 76.dp) }
            Picks(
                label = MR.strings.neiro_icon_colors,
                all = IconColor.entries,
                picked = icon.color,
                title = { it.title },
                onPick = preferences.color::set,
                size = look.swatch,
                markOf = { look.swatchMark(it) },
                foot = look.swatchFoot,
            ) {
                Spacer(
                    Modifier
                        .size(look.swatch)
                        .background(colorResource(it.tile), look.swatchShape)
                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = HAIRLINE), look.swatchShape),
                )
            }
            SwitchPreferenceWidget(
                modifier = Modifier.padding(horizontal = (SheetInset - lookMargin(16.dp)).coerceAtLeast(0.dp)),
                title = stringResource(MR.strings.neiro_icon_follow),
                checked = mark == null,
                onCheckedChanged = preferences::followLook,
            )
        }
    }
}

@Composable
private fun pickedIcon(): LauncherIcon {
    val preferences = IconPreferences.instance
    val mark by remember { preferences.mark }.collectAsState()
    val color by remember { preferences.color }.collectAsState()
    val look by remember { LookPreferences.instance.look }.collectAsState()
    return LauncherIcon(mark ?: IconMark.of(look), color)
}

/** [all] side by side, each as wide; the look marks the one [picked], which is [size] large and has [foot] under it. */
@Composable
private fun <T> Picks(
    label: StringResource,
    all: List<T>,
    picked: T,
    title: (T) -> StringResource,
    onPick: (T) -> Unit,
    size: DpSize,
    markOf: @Composable (Density.() -> Rect) -> Modifier,
    foot: Dp,
    picture: @Composable (T) -> Unit,
) {
    val at by animateFloatAsState(all.indexOf(picked).toFloat(), label = "picked")
    var width by remember { mutableIntStateOf(0) }
    val mark = markOf {
        val side = SIDE.toPx()
        val middle = side + (width - side * 2) / all.size * (at + 0.5f)
        val around = Size((size.width + AROUND * 2).toPx(), (size.height + AROUND * 2).toPx())
        Rect(Offset(middle - around.width / 2, 0f), around)
    }
    val name = stringResource(label)
    Row(
        Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            .then(mark)
            .padding(start = SIDE, end = SIDE, bottom = foot)
            .selectableGroup()
            .semantics { contentDescription = name },
    ) {
        all.forEach { item ->
            val itemName = stringResource(title(item))
            Box(
                Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.medium)
                    .selectable(item == picked, role = Role.RadioButton) { onPick(item) }
                    .semantics { contentDescription = itemName }
                    .padding(vertical = AROUND),
                contentAlignment = Alignment.Center,
            ) { picture(item) }
        }
    }
}

/** [icon] as a launcher draws it, in the device's shape. */
@Composable
private fun LauncherPicture(icon: LauncherIcon, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val drawable = remember(icon, context) { context.getDrawable(icon.icon) as AdaptiveIconDrawable }
    val hairline = MaterialTheme.colorScheme.onSurface.copy(alpha = HAIRLINE)
    Canvas(modifier.size(size)) {
        drawable.setBounds(0, 0, this.size.width.toInt(), this.size.height.toInt())
        drawIntoCanvas { drawable.draw(it.nativeCanvas) }
        // The path is the drawable's own, set anew with its bounds
        val shape = Path().apply { addPath(drawable.iconMask.asComposePath()) }
        drawPath(shape, hairline, style = Stroke(1.dp.toPx()))
    }
}

/** The launch animation of [icon], once for each and again at a tap. */
@Composable
private fun LaunchPicture(icon: LauncherIcon, modifier: Modifier) {
    val context = LocalContext.current
    val splash = remember(icon, context) { icon.splash(context) }
    var isOpen by remember { mutableStateOf(false) }
    LaunchedEffect(splash) {
        // The sheet is still on its way up
        if (!isOpen) delay(SHEET_OPENS)
        isOpen = true
        splash.start()
    }
    val name = stringResource(MR.strings.neiro_icon_launch)
    val shape = MaterialTheme.shapes.large
    Box(
        modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(shape)
            .background(colorResource(icon.mark.splashBackground))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = HAIRLINE), shape)
            .clickable(role = Role.Button) {
                splash.reset()
                splash.start()
            }
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        // The drawing is the launch's whole canvas, larger than the mark
        AndroidView(
            factory = ::ImageView,
            modifier = Modifier.requiredSize(260.dp),
            update = { it.setImageDrawable(splash) },
        )
    }
}

private const val SHEET_OPENS = 250L

/** Or the lightest has no edge on a light ground, and the darkest none on a dark one. */
private const val HAIRLINE = 0.14f

/** At the sides of the rows. */
private val SIDE = 16.dp

/** Between a picture and the mark around it, with the mark. */
private val AROUND = 7.dp
