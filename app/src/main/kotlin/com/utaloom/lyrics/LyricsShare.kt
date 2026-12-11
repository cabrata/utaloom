package com.utaloom.lyrics

import com.utaloom.data.Song
import com.utaloom.shared.Lyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.font.FontRenderContext
import java.awt.font.LineBreakMeasurer
import java.awt.font.TextAttribute
import java.awt.font.TextLayout
import java.awt.geom.AffineTransform
import java.awt.geom.CubicCurve2D
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.text.AttributedString
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter

object LyricsShare {
    const val maxLines = 6
    private fun link(song: Song) = song.id.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }?.let { "https://music.youtube.com/watch?v=$it" }

    fun selected(lyrics: Lyrics, indices: Set<Int>): List<String> {
        require(indices.size in 1..maxLines) { "Select 1 to $maxLines lyric lines." }
        require(indices.all { it in lyrics.lines.indices && lyrics.lines[it].text.isNotBlank() }) { "Select non-empty lyric lines." }
        return indices.sorted().map { lyrics.lines[it].text.trim() }
    }

    fun text(song: Song, lyrics: Lyrics, indices: Set<Int>): String =
        selected(lyrics, indices).joinToString("\n") + "\n\n${song.title} - ${song.artistText}" + (link(song)?.let { "\n$it" } ?: "")

    fun copy(song: Song, lyrics: Lyrics, indices: Set<Int>) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text(song, lyrics, indices)), null)
    }

    fun image(song: Song, lyrics: Lyrics, indices: Set<Int>): BufferedImage {
        val lines = selected(lyrics, indices)
        require(lines.sumOf { it.length } + song.title.length + song.artistText.length <= 4_000) { "Selection is too long for one image. Choose fewer lines." }
        val context = FontRenderContext(AffineTransform(), true, true)
        fun wrap(text: String, size: Int, style: Int) = text.lines().flatMap { paragraph ->
            val value = AttributedString(paragraph.ifEmpty { " " }).apply { addAttribute(TextAttribute.FONT, Font(Font.DIALOG, style, size)) }
            val measurer = LineBreakMeasurer(value.iterator, context)
            buildList { while (measurer.position < value.iterator.endIndex) add(measurer.nextLayout(936f)) }
        }
        val header = wrap(song.title, 34, Font.BOLD) + wrap(song.artistText, 27, Font.PLAIN)
        val body = lines.flatMap { wrap(it, 48, Font.BOLD) }
        val footer = wrap("Utaloom" + (link(song)?.let { "\n$it" } ?: ""), 24, Font.PLAIN)
        fun height(layouts: List<TextLayout>) = layouts.sumOf { ((it.ascent + it.descent + it.leading) * 1.3f).toDouble() }.toFloat()
        val height = (height(header) + height(body) + height(footer) + 264).toInt().coerceAtLeast(640)
        require(height <= 4096) { "Selection is too long for one image. Choose fewer lines." }
        return BufferedImage(1080, height, BufferedImage.TYPE_INT_RGB).also { image ->
            val g = image.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                g.color = Color(0x101B2A); g.fillRect(0, 0, image.width, image.height)
                // Blue woven threads carry Utaloom identity without a downloaded logo or artwork.
                g.color = Color(0x0A84FF); g.stroke = BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                for (i in 0..2) g.draw(CubicCurve2D.Float(840f, 38f + i * 10, 890f, 105f - i * 12, 970f, 15f + i * 12, 1008f, 80f - i * 10))
                var y = 112f
                fun draw(layouts: List<TextLayout>, color: Color) {
                    g.color = color
                    for (layout in layouts) { y += layout.ascent; layout.draw(g, 72f, y); y += layout.descent + layout.leading + (layout.ascent + layout.descent + layout.leading) * .3f }
                }
                draw(header, Color(0xC4CFDC)); y += 48
                draw(body, Color.WHITE); y = image.height - 56f - height(footer)
                draw(footer, Color(0xC4CFDC))
            } finally { g.dispose() }
        }
    }

    /** Atomic replacement only: export failure never falls back to truncating an existing file. */
    fun writePngAtomically(file: File, image: BufferedImage) {
        val target = file.toPath().toAbsolutePath()
        require(!Files.exists(target, LinkOption.NOFOLLOW_LINKS) || Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) { "Choose a regular PNG file." }
        val tmp = Files.createTempFile(target.parent, ".utaloom-", ".png")
        try {
            runCatching { Files.setPosixFilePermissions(tmp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
            check(ImageIO.write(image, "png", tmp.toFile())) { "PNG encoder unavailable." }
            java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.WRITE).use { it.force(true) }
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(tmp) }
    }

    suspend fun savePng(song: Song, lyrics: Lyrics, indices: Set<Int>): Boolean {
        selected(lyrics, indices)
        val file = withContext(Dispatchers.Swing) {
            val chooser = JFileChooser().apply {
                isAcceptAllFileFilterUsed = false
                fileFilter = FileNameExtensionFilter("Lyrics PNG image", "png")
                selectedFile = File(song.title.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(100).ifBlank { "utaloom-lyrics" } + ".png")
            }
            if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) null else {
                val chosen = chooser.selectedFile
                val target = if (chosen.name.endsWith(".png", true)) chosen else File(chosen.path + ".png")
                if (target.exists() && JOptionPane.showConfirmDialog(null, "Replace ${target.name}?", "Confirm overwrite", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) null else target
            }
        } ?: return false
        withContext(Dispatchers.IO) {
            val image = image(song, lyrics, indices)
            currentCoroutineContext().ensureActive()
            writePngAtomically(file, image)
        }
        return true
    }
}
