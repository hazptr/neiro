package neiro.flows

import dev.zacsweers.metro.createGraphFactory
import mihon.app.di.AppGraph
import neiro.downloads.NotOnSourceGraph
import neiro.downloads.OwnDownloadsGraph
import neiro.downloads.QueueReceiverGraph
import neiro.setup.SetupGraph
import org.junit.Assert.assertSame
import org.robolectric.RuntimeEnvironment

/** The classes around the downloads' place need each other. The app's graph makes them, whichever is asked for first. */
class DownloadGraphFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) = home.isSetUp()

    override val parts = listOf<Phone.() -> Unit>({
        val asks = listOf<(AppGraph) -> Any>(
            { it.downloadManager },
            { (it as QueueReceiverGraph).downloadQueue },
            { (it as OwnDownloadsGraph).ownDownloads },
            { (it as NotOnSourceGraph).downloadLocation },
            // Has the folder's request
            { (it as SetupGraph).otherFolder },
        )
        asks.forEach { first ->
            val cold = createGraphFactory<AppGraph.Factory>().create(RuntimeEnvironment.getApplication(), false)
            val made = first(cold)
            asks.forEach { it(cold) }
            assertSame(made, first(cold))
        }
    })
}
