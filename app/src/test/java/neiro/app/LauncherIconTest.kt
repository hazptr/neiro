package neiro.app

import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import eu.kanade.tachiyomi.R
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import neiro.look.Look
import neiro.look.LookPreferences
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LauncherIconTest {

    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val looks = LookPreferences(store)
    private val icons = IconPreferences(store, looks)

    @Test
    fun `until something is picked the mark is the look's and the color teal`() {
        inEveryLook() shouldBe IconMark.entries.map { LauncherIcon(it, IconColor.Teal) }
    }

    @Test
    fun `a color picked stays in every look, and the mark still follows it`() {
        icons.color.set(IconColor.Red)
        inEveryLook() shouldBe IconMark.entries.map { LauncherIcon(it, IconColor.Red) }
    }

    @Test
    fun `a mark picked stays in every look, also the one that was shown`() {
        icons.color.set(IconColor.Red)
        icons.mark.set(icons.current.mark)
        inEveryLook().distinct() shouldBe listOf(LauncherIcon(IconMark.Line, IconColor.Red))
    }

    @Test
    fun `following the look off fixes the mark shown, on lets it go, and the color stays`() {
        icons.color.set(IconColor.Blue)
        looks.look.set(Look.CUT)
        icons.followLook(false)
        inEveryLook().distinct() shouldBe listOf(LauncherIcon(IconMark.Cut, IconColor.Blue))
        icons.followLook(true)
        inEveryLook() shouldBe IconMark.entries.map { LauncherIcon(it, IconColor.Blue) }
    }

    @Test
    fun `a mark and a color this version doesn't have are as good as none`() {
        store.getString(Preference.appStateKey("neiro_icon")).set("Gone")
        store.getString(Preference.appStateKey("neiro_icon_color")).set("Gone")
        inEveryLook() shouldBe IconMark.entries.map { LauncherIcon(it, IconColor.Teal) }
    }

    @Test
    fun `every icon has its own launcher entry, picture and launch theme`() {
        val made = LauncherIcon.all.map { icon ->
            val files = "${icon.mark}_${icon.color}"
            R.style::class.java.getField("Theme_Neiro_SplashScreen_$files").getInt(null) shouldBe icon.splashTheme
            R.mipmap::class.java.getField("ic_launcher_${files.lowercase()}").getInt(null) shouldBe icon.icon
            Entry(icon.alias, "@mipmap/ic_launcher_${files.lowercase()}", isOn = icon == LauncherIcon.First)
        }
        entries shouldContainExactlyInAnyOrder made
    }

    @Test
    fun `one entry is on, turned on before the others go off, and only the manifest's is ever disabled`() {
        val isOn = entries.associate { it.name to it.isOn }
        LauncherIcon.all.forEach { icon ->
            val states = launcherStates(icon)
            val on = states.filter { (entry, state) ->
                when (state) {
                    COMPONENT_ENABLED_STATE_DEFAULT -> isOn.getValue(entry.alias)
                    else -> state == COMPONENT_ENABLED_STATE_ENABLED
                }
            }
            on.keys shouldBe setOf(icon)
            states.keys.first() shouldBe icon
            states.filterValues { it == COMPONENT_ENABLED_STATE_DISABLED }.keys shouldBe
                setOf(LauncherIcon.First) - icon
        }
    }

    private fun inEveryLook() = listOf(Look.LINE, Look.CUT, Look.MATERIAL).map {
        looks.look.set(it)
        icons.current
    }

    private data class Entry(val name: String, val picture: String, val isOn: Boolean)

    /** What is in the launcher by the app's manifests. */
    private val entries = listOf("src/main/AndroidManifest.xml", "src/icons/AndroidManifest.xml").flatMap { file ->
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(file))
        listOf("activity", "activity-alias").flatMap { manifest.getElementsByTagName(it).elements() }
    }.filter { entry ->
        entry.getElementsByTagName("category").elements()
            .any { it.getAttribute("android:name") == "android.intent.category.LAUNCHER" }
    }.map {
        Entry(
            it.getAttribute("android:name"),
            it.getAttribute("android:icon"),
            it.getAttribute("android:enabled") != "false",
        )
    }

    private fun org.w3c.dom.NodeList.elements() = List(length) { item(it) as Element }
}
