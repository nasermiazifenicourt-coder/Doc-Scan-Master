package bd.docscanner.app

import org.junit.Test
import java.io.File

class PdfWriterTest {
    private fun jpeg(w: Int, h: Int): ByteArray = File(if (w < h) "/tmp/test_a.jpg" else "/tmp/test_b.jpg").readBytes()

    private fun specs(): Pair<List<Exporter.PageSpec>, Map<Char, Int>> {
        val text = listOf("Hello", "বাংলা", "পরীক্ষা")
        val chars = LinkedHashMap<Char, Int>()
        val words = text.mapIndexed { i, t ->
            t.forEach { c -> if (!chars.containsKey(c)) chars[c] = chars.size + 1 }
            Ocr.Word(t, 60, 150 + i * 60, 60 + t.length * 30, 190 + i * 60)
        }
        val s1 = Exporter.PageSpec(jpeg(600, 800), 600, 800, 0f, 0f, 595f, 793f, 595f, 842f, words, 600, 800)
        val s2 = Exporter.PageSpec(jpeg(800, 600), 800, 600, 0f, 100f, 842f, 631f, 842f, 595f, emptyList(), 800, 600)
        return Pair(listOf(s1, s2), chars)
    }

    @Test
    fun writePlainAndEncrypted() {
        val (sp, ch) = specs()
        File("/tmp/ds_plain.pdf").outputStream().use { Exporter.writePdf(it, sp, ch, "t", true, "") }
        File("/tmp/ds_enc.pdf").outputStream().use { Exporter.writePdf(it, sp, ch, "t", true, "1234") }
    }
}
