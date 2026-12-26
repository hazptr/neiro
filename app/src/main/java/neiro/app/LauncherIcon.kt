package neiro.app

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityManager.TaskDescription
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ComponentEnabledSetting
import android.graphics.drawable.AnimatedVectorDrawable
import android.os.Build
import android.os.Bundle
import android.view.ContextThemeWrapper
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.IntegerRes
import androidx.annotation.StyleRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.toBitmap
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.main.MainActivity
import mihon.core.metro.metroGraph
import neiro.look.Look
import neiro.look.LookPreferences
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** The N of the launcher icon, the launch animation, the logo and the notifications. Stored and in [LauncherIcon.alias] by name. */
enum class IconMark(
    val title: StringResource,
    @DrawableRes val splash: Int,
    @ColorRes val splashBackground: Int,
    @IntegerRes val splashDuration: Int,
    @DrawableRes val small: Int,
) {
    Line(
        MR.strings.neiro_look_line,
        R.drawable.neiro_splash_line,
        R.color.neiro_splash_line_background,
        R.integer.neiro_splash_line_duration,
        R.drawable.ic_mihon,
    ),
    Cut(
        MR.strings.neiro_look_cut,
        R.drawable.neiro_splash_cut,
        R.color.neiro_splash_cut_background,
        R.integer.neiro_splash_cut_duration,
        R.drawable.neiro_mark_cut,
    ),
    Material(
        MR.strings.neiro_look_material,
        R.drawable.neiro_splash_material,
        R.color.neiro_splash_material_background,
        R.integer.neiro_splash_material_duration,
        R.drawable.neiro_mark_material,
    ),
    ;

    companion object {
        fun of(look: Look) = when (look) {
            Look.LINE -> Line
            Look.CUT -> Cut
            Look.MATERIAL -> Material
        }
    }
}

/**
 * The launcher icon's color, [ink] that of the mark where it stands on its own. The app's one list of them; the files
 * come from a generator, see PORTING.md. Stored and in [LauncherIcon.alias] by name.
 */
enum class IconColor(
    val title: StringResource,
    @ColorRes val tile: Int,
    @ColorRes val ink: Int,
    private val line: IconFiles,
    private val cut: IconFiles,
    private val material: IconFiles,
) {
    Teal(
        MR.strings.neiro_icon_teal,
        R.color.ic_launcher_teal,
        R.color.neiro_splash_ink_teal,
        IconFiles(R.mipmap.ic_launcher_line_teal, R.style.Theme_Neiro_SplashScreen_Line_Teal),
        IconFiles(R.mipmap.ic_launcher_cut_teal, R.style.Theme_Neiro_SplashScreen_Cut_Teal),
        IconFiles(R.mipmap.ic_launcher_material_teal, R.style.Theme_Neiro_SplashScreen_Material_Teal),
    ),
    Blue(
        MR.strings.neiro_icon_blue,
        R.color.ic_launcher_blue,
        R.color.neiro_splash_ink_blue,
        IconFiles(R.mipmap.ic_launcher_line_blue, R.style.Theme_Neiro_SplashScreen_Line_Blue),
        IconFiles(R.mipmap.ic_launcher_cut_blue, R.style.Theme_Neiro_SplashScreen_Cut_Blue),
        IconFiles(R.mipmap.ic_launcher_material_blue, R.style.Theme_Neiro_SplashScreen_Material_Blue),
    ),
    Purple(
        MR.strings.neiro_icon_purple,
        R.color.ic_launcher_purple,
        R.color.neiro_splash_ink_purple,
        IconFiles(R.mipmap.ic_launcher_line_purple, R.style.Theme_Neiro_SplashScreen_Line_Purple),
        IconFiles(R.mipmap.ic_launcher_cut_purple, R.style.Theme_Neiro_SplashScreen_Cut_Purple),
        IconFiles(R.mipmap.ic_launcher_material_purple, R.style.Theme_Neiro_SplashScreen_Material_Purple),
    ),
    Red(
        MR.strings.neiro_icon_red,
        R.color.ic_launcher_red,
        R.color.neiro_splash_ink_red,
        IconFiles(R.mipmap.ic_launcher_line_red, R.style.Theme_Neiro_SplashScreen_Line_Red),
        IconFiles(R.mipmap.ic_launcher_cut_red, R.style.Theme_Neiro_SplashScreen_Cut_Red),
        IconFiles(R.mipmap.ic_launcher_material_red, R.style.Theme_Neiro_SplashScreen_Material_Red),
    ),
    Yellow(
        MR.strings.neiro_icon_yellow,
        R.color.ic_launcher_yellow,
        R.color.neiro_splash_ink_yellow,
        IconFiles(R.mipmap.ic_launcher_line_yellow, R.style.Theme_Neiro_SplashScreen_Line_Yellow),
        IconFiles(R.mipmap.ic_launcher_cut_yellow, R.style.Theme_Neiro_SplashScreen_Cut_Yellow),
        IconFiles(R.mipmap.ic_launcher_material_yellow, R.style.Theme_Neiro_SplashScreen_Material_Yellow),
    ),
    Paper(
        MR.strings.neiro_icon_paper,
        R.color.ic_launcher_paper,
        R.color.neiro_splash_ink_paper,
        IconFiles(R.mipmap.ic_launcher_line_paper, R.style.Theme_Neiro_SplashScreen_Line_Paper),
        IconFiles(R.mipmap.ic_launcher_cut_paper, R.style.Theme_Neiro_SplashScreen_Cut_Paper),
        IconFiles(R.mipmap.ic_launcher_material_paper, R.style.Theme_Neiro_SplashScreen_Material_Paper),
    ),
    ;

    internal fun files(mark: IconMark) = when (mark) {
        IconMark.Line -> line
        IconMark.Cut -> cut
        IconMark.Material -> material
    }
}

class IconFiles(@DrawableRes val launcher: Int, @StyleRes val splashTheme: Int)

/**
 * The app's face: launcher icon, launch animation, and the mark for notifications and the logo.
 *
 * [alias] is the launcher entry in the manifest. Launchers keep it with the icon on the home screen, so it never
 * changes its name. Everything else that opens the app names MainActivity, which works whichever alias is on.
 */
internal data class LauncherIcon(val mark: IconMark, val color: IconColor) {

    val alias get() = "neiro.icon.$mark$color"
    val icon @DrawableRes get() = color.files(mark).launcher
    val splashTheme @StyleRes get() = color.files(mark).splashTheme

    /** Its launch animation. The color comes from the theme. */
    fun splash(context: Context) =
        ContextThemeWrapper(context, splashTheme).getDrawable(mark.splash) as AnimatedVectorDrawable

    companion object {
        /** The one a new install starts with, and the only one that is on in the manifest. */
        val First = LauncherIcon(IconMark.Line, IconColor.Teal)

        val all = IconMark.entries.flatMap { mark -> IconColor.entries.map { LauncherIcon(mark, it) } }

        val current get() = IconPreferences.instance.current
    }
}

/** The icon picked. App state like the look, which it follows until a mark is picked: it doesn't travel with a backup. */
@Inject
@SingleIn(AppScope::class)
class IconPreferences(preferenceStore: PreferenceStore, private val looks: LookPreferences) {

    /** Null follows the look, and so does a mark this version doesn't have. */
    val mark: Preference<IconMark?> = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_icon"),
        defaultValue = null,
        serializer = { it?.name.orEmpty() },
        deserializer = { name -> IconMark.entries.find { it.name == name } },
    )

    val color = preferenceStore.getEnum(Preference.appStateKey("neiro_icon_color"), IconColor.Teal)

    internal val current get() = LauncherIcon(mark.get() ?: IconMark.of(looks.look.get()), color.get())

    /** Back to the look's mark, or fixed to the one shown. */
    fun followLook(follow: Boolean) = mark.set(if (follow) null else current.mark)

    companion object {
        val instance: IconPreferences by lazy { Injekt.get<Application>().metroGraph<IconGraph>().iconPreferences }
    }
}

@ContributesTo(AppScope::class)
interface IconGraph {
    val iconPreferences: IconPreferences
}

/** The mark, one color on nothing: notifications and the logo. */
val neiroMark: Int
    @DrawableRes get() = LauncherIcon.current.mark.small

/** The logo's color. */
@Composable
fun neiroInk(): Color = colorResource(LauncherIcon.current.color.ink)

/**
 * What each entry is set to with [on] in the launcher. [on] comes first: a launcher that sees none in between may drop
 * the app from the home screen.
 */
internal fun launcherStates(on: LauncherIcon): Map<LauncherIcon, Int> =
    LauncherIcon.all.sortedByDescending { it == on }.associateWith {
        when {
            (it == on) == (it == LauncherIcon.First) -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            it == on -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else -> PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
    }

/** Makes the launcher entry and the launch animation those of the icon picked, wherever and however that was changed. */
internal object LauncherIconSwitch : Application.ActivityLifecycleCallbacks {

    private var shown: LauncherIcon? = null

    /**
     * When the app goes to the background, not at once: turning off the entry an app was opened from can close it.
     * Android removes every task opened from an entry set to disabled, but not from one put back to a default that is
     * off, so only leaving [LauncherIcon.First] costs the app its place in recents. Not while another app's screen is open on top of
     * ours, such as a file picker. A switch that was missed is made the next time.
     */
    fun onAppStop(context: Context) {
        val packages = context.packageManager
        val wanted = LauncherIcon.current
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        if (packages.queryIntentActivities(launcher, 0).singleOrNull()?.activityInfo?.name == wanted.alias) return
        if (context.getSystemService<ActivityManager>()!!.appTasks.any { it.isUnderAnother() }) return
        val changes = launcherStates(wanted).mapKeys { ComponentName(context.packageName, it.key.alias) }
            .filter { (name, state) -> packages.getComponentEnabledSetting(name) != state }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.setComponentEnabledSettings(
                changes.map { (name, state) -> ComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP) },
            )
        } else {
            changes.forEach { (name, state) ->
                packages.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    private fun ActivityManager.AppTask.isUnderAnother(): Boolean {
        val top = taskInfo?.topActivity ?: return false
        return top.packageName != BuildConfig.APPLICATION_ID
    }

    /**
     * What only an activity can set: the theme Android draws the next launch with, and the icon in recents, which is
     * otherwise that of the entry the app was opened from, or a blank one once that is off.
     */
    private fun show(activity: Activity) {
        if (activity !is MainActivity) return
        val wanted = LauncherIcon.current
        if (wanted == shown) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            activity.splashScreen.setSplashScreenTheme(wanted.splashTheme)
        }
        if (shown != null || activity.componentName.className != wanted.alias) {
            // Launchers only read a bitmap here, not a resource
            @Suppress("DEPRECATION")
            activity.setTaskDescription(TaskDescription(null, activity.getDrawable(wanted.icon)?.toBitmap()))
        }
        shown = wanted
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = show(activity)
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = show(activity)
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
