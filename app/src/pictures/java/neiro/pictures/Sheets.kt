package neiro.pictures

import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/** Pictures beside and below each other, for a look at many at once. */
private class Cell(val picture: BufferedImage, val label: String, val isMarked: Boolean = false)

/** All looks and fonts of a screen in one size and direction, for each of [screens]; the [findings] in the labels. */
internal fun sheets(out: File, screens: List<String>, findings: List<Finding>) {
    val folder = File(out, "sheets")
    val found = findings.groupBy({ it.screen to it.shot }, { it.kind })
    val kinds = Shot.all.groupBy { kind(it.name) }
    screens.flatMap { screen -> kinds.map { (kind, shots) -> Triple(screen, kind, shots) } }.parallelStream()
        .forEach { (screen, kind, shots) ->
            val cells = shots.filter { File(out, "$screen/${it.name}.png").exists() }.map { shot ->
                val marks = found[screen to shot.name].orEmpty().distinct().sorted()
                val label = (listOf(shot.name.removePrefix("$kind-")) + marks).joinToString(" ")
                Cell(small(ImageIO.read(File(out, "$screen/${shot.name}.png"))), label, marks.isNotEmpty())
            }
            val columns = if (shots.first().size.run { width > height }) 2 else 6
            if (cells.isNotEmpty()) write(cells.chunked(columns), File(folder, "$screen-$kind.jpg"))
        }
    println("Sheets: $folder")
}

/** How many pictures of each of [screens] aren't as in [before], and a sheet of those that changed most. */
internal fun changes(before: File, out: File, screens: List<String>) {
    val folder = File(out, "changes")
    folder.deleteRecursively()
    val lines = screens.parallelStream().map { screen ->
        val shots = File(out, screen).listFiles()!!.associateWith { changed(File(before, "$screen/${it.name}"), it) }
        // Less is the shade of an edge
        val moved = shots.filterValues { it > 0.0002 }.entries.sortedByDescending { it.value }
        // One of each size and direction first, else the largest change is six times the same
        val most = moved.groupBy { kind(it.key.name) }.values.flatMap { it.withIndex() }.sortedBy { it.index }.take(9)
        val cells = most.map { it.value }.flatMap { (after, share) ->
            val old = File(before, "$screen/${after.name}").takeIf { it.exists() }
            listOfNotNull(old?.let { Cell(small(ImageIO.read(it)), "before") }) +
                Cell(small(ImageIO.read(after)), "${after.nameWithoutExtension} ${"%.1f".format(share * 100)}%")
        }
        if (cells.isNotEmpty()) write(cells.chunked(6), File(folder, "$screen.jpg"))
        "$screen: ${moved.size} of ${shots.size} changed".takeIf { moved.isNotEmpty() }
    }.toList().filterNotNull()
    lines.forEach(::println)
    println("${screens.size - lines.size} of ${screens.size} screens as before")
    if (lines.isNotEmpty()) println("Changes: $folder")
}

/** Its size and direction. */
private fun kind(shot: String) = shot.split('-').take(2).joinToString("-")

/** How much of two pictures differs, 0 to 1. */
private fun changed(before: File, after: File): Double {
    if (!before.exists()) return 1.0
    if (before.readBytes().contentEquals(after.readBytes())) return 0.0
    val (one, two) = listOf(before, after).map { ImageIO.read(it) }
    if (one.width != two.width || one.height != two.height) return 1.0
    val (old, new) = listOf(one, two).map { it.getRGB(0, 0, it.width, it.height, null, 0, it.width) }
    return old.indices.count { at ->
        listOf(0, 8, 16).sumOf { abs((old[at] shr it and 255) - (new[at] shr it and 255)) } > 36
    } / old.size.toDouble()
}

/** Halved until a few fit beside each other. */
private fun small(picture: BufferedImage): BufferedImage {
    if (picture.width <= 640) return picture
    val half = BufferedImage(picture.width / 2, picture.height / 2, BufferedImage.TYPE_INT_RGB)
    half.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        drawImage(picture, 0, 0, half.width, half.height, null)
        dispose()
    }
    return small(half)
}

private fun write(rows: List<List<Cell>>, file: File) {
    val gap = 8
    val label = 24
    val sheet = BufferedImage(
        rows.maxOf { row -> row.sumOf { it.picture.width + gap } },
        rows.sumOf { row -> row.maxOf { it.picture.height } + label },
        BufferedImage.TYPE_INT_RGB,
    )
    val graphics = sheet.createGraphics()
    var top = 0
    for (row in rows) {
        var left = 0
        for (cell in row) {
            graphics.color = if (cell.isMarked) Color.ORANGE else Color.WHITE
            graphics.drawString(cell.label, left, top + 16)
            graphics.drawImage(cell.picture, left, top + label, null)
            left += cell.picture.width + gap
        }
        top += row.maxOf { it.picture.height } + label
    }
    graphics.dispose()
    file.parentFile!!.mkdirs()
    ImageIO.write(sheet, "jpg", file)
}
