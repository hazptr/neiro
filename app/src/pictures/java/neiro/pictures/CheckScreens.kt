package neiro.pictures

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.browse.components.GlobalSearchCardRow
import eu.kanade.presentation.browse.components.GlobalSearchLoadingResultItem
import eu.kanade.presentation.browse.components.GlobalSearchResultItem
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import neiro.look.LoadingSign
import neiro.look.lookLoadingAt
import neiro.network.CheckBox
import neiro.network.CheckMessage
import neiro.network.CheckRow
import neiro.network.CheckText
import neiro.network.CheckTitle
import neiro.network.FullCheck
import neiro.network.ReaderCheckPanel
import neiro.network.SilentCheck
import neiro.network.SourceCheck
import neiro.network.readerGround
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.AlertDialogContent
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen

/** The dialog for a site's check, over a series; [isFound]: the box on its page. */
@Composable
internal fun Check(host: String, isFound: Boolean) {
    Reading()
    Box(
        Modifier.fillMaxSize().background(DrawerDefaults.scrimColor).safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            // As wide as Android has it on a small phone
            modifier = Modifier.widthIn(max = 324.dp),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
        ) {
            val page = drawnPage()
            AlertDialogContent(
                title = { CheckTitle {} },
                text = {
                    CheckText(host, page, page.box.takeIf { isFound }, !isFound, LocalWindowInfo.current.containerSize)
                },
                buttons = { TextButton(onClick = {}) { Text(stringResource(MR.strings.action_cancel)) } },
            )
        }
    }
}

@Composable
internal fun CheckInFull() = FullCheck("harbour.example", drawnPage()) {}

/** In the page of a source, in place of its covers. */
@Composable
internal fun CheckOfSource(isFound: Boolean) = SourcePage {
    SourceCheck(onCancel = {}, onWebViewClick = {}) { DrawnBox(isFound) }
}

@Composable
internal fun CheckOfSourceRuns() = SourcePage {
    LoadingScreen()
    SilentCheck(isSlow = true, onShow = {}, onCancel = {}, at = lookLoadingAt())
}

@Composable
private fun SourcePage(content: @Composable () -> Unit) = Scaffold(topBar = { AppBar("Harbour") }) { padding ->
    Box(Modifier.padding(padding)) { content() }
}

/** A search in several sources: one wants a check, one still looks, one has nothing. */
@Composable
internal fun CheckRows() = Scaffold(topBar = { AppBar("Search") }) { padding ->
    Column(Modifier.padding(padding)) {
        GlobalSearchResultItem("Harbour", "English", onClick = {}) { CheckRow {} }
        GlobalSearchResultItem("Lighthouse", "English", onClick = {}) { GlobalSearchLoadingResultItem() }
        GlobalSearchResultItem("Pier", "English", onClick = {}) {
            GlobalSearchCardRow(emptyList(), { error("None") }, {}, {})
        }
    }
}

/** The message of [hosts] over a tab. */
@Composable
internal fun CheckSaid(hosts: Set<String>, content: @Composable () -> Unit) {
    Tab(TopLevelRoute.History, content = content)
    CheckMessage(hosts, isThere = true, onVerify = {}, onClose = {}, isWide = true)
}

/** The message over the bar of a series. */
@Composable
internal fun CheckSaidOnSeries(host: String) {
    Reading()
    CheckMessage(setOf(host), isThere = true, onVerify = {}, onClose = {}, isWide = true)
}

@Composable
internal fun CheckSaidInReader(host: String) {
    Reader()
    CheckMessage(setOf(host), isThere = true, onVerify = {}, onClose = {}, isWide = false)
}

@Composable
internal fun CheckInReader(isFound: Boolean) {
    Art()
    ReaderCheckPanel(MaterialTheme.colorScheme.background, onCancel = {}, onWebViewClick = {}) { DrawnBox(isFound) }
}

@Composable
internal fun CheckInReaderRuns() {
    Art()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSign() }
    val ground = readerGround(MaterialTheme.colorScheme.background)
    SilentCheck(isSlow = true, onShow = {}, onCancel = {}, at = 0.5f, ground)
}

@Composable
private fun DrawnBox(isFound: Boolean) {
    val page = drawnPage()
    CheckBox(page, page.box.takeIf { isFound }, !isFound, LocalWindowInfo.current.containerSize)
}

@Composable
private fun drawnPage(): DrawnPage {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val density = LocalDensity.current.density
    return remember(context) { DrawnPage(context, isDark, density) }
}

/** The site's page with the box to tick, as the WebView would show it. */
private class DrawnPage(context: Context, private val isDark: Boolean, private val density: Float) : View(context) {
    val box = Rect(px(16), px(180), px(316), px(245))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun px(dp: Int) = (dp * density).toInt()

    override fun onDraw(canvas: Canvas) {
        val ink = if (isDark) Color.rgb(217, 217, 217) else Color.rgb(49, 49, 49)
        canvas.drawColor(if (isDark) Color.rgb(34, 34, 34) else Color.WHITE)
        fun write(words: String, size: Int, x: Int, y: Int) {
            paint.style = Paint.Style.FILL
            paint.color = ink
            paint.textSize = px(size).toFloat()
            canvas.drawText(words, px(x).toFloat(), px(y).toFloat(), paint)
        }
        write("harbour.example", 26, 16, 90)
        write("Performing security verification", 18, 16, 140)
        paint.color = if (isDark) Color.rgb(35, 35, 35) else Color.rgb(250, 250, 250)
        canvas.drawRect(box, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = if (isDark) Color.rgb(121, 121, 121) else Color.rgb(224, 224, 224)
        canvas.drawRect(box, paint)
        paint.strokeWidth = 2 * density
        paint.color = ink
        canvas.drawRect(Rect(px(32), px(200), px(56), px(224)), paint)
        write("Verify you are human", 14, 68, 217)
    }
}
