package org.shuttlelab.secretary.voice

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceInputTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun revisionsReplaceOnlyTheUnfinishedWords() {
        val stream = Transcript()
        assertEquals("Buy", stream.apply("""[{"type":"partial","tail":[{"text":"Buy"}]}]"""))
        assertEquals("Buy milk", stream.apply("""[{"type":"partial","open":[{"text":"Buy"}],"tail":[{"text":"milk"}]}]"""))
        assertEquals("Buy milk. Call", stream.apply("""[
            {"type":"commit","words":[{"text":"Buy","start":0.2},{"text":"milk."}]},
            {"type":"eou","p":0.9},
            {"type":"partial","open":[],"tail":[{"text":"Call"}]}]"""))
        assertEquals("Buy milk. Call", stream.apply("[]"))
        assertEquals("Buy milk. Call John.", stream.apply("""[
            {"type":"commit","words":[{"text":"Call"},{"text":"John."}]},
            {"type":"partial","open":[],"tail":[]}]""", finished = true))
    }

    @Test fun chineseWordsJoinAcrossChunksAndCorrections() {
        val stream = Transcript()
        stream.apply("""[{"type":"commit","words":[{"text":"明"},{"text":"天","join":true}]}]""")
        assertEquals("明天8点", stream.apply("""[{"type":"partial","tail":[{"text":"8","join":true},{"text":"点","join":true}]}]"""))
        assertEquals("明天9点。", stream.apply("""[{"type":"replace","words":[{"text":"明天9点。"}]}]""", finished = true))
    }

    @Test fun noFinalSpeechLeavesTheDraftAlone() {
        val stream = Transcript()
        stream.apply("""[{"type":"partial","tail":[{"text":"noise"}]}]""")
        assertEquals("already typed", appendDictation("already typed", stream.apply("[]", finished = true)))
        assertEquals("明天去开会", appendDictation("明天", "去开会"))
        assertEquals("Buy milk", appendDictation("Buy", "milk"))
        assertEquals("Buy milk", appendDictation("Buy ", "milk"))
    }

    @Test fun modelInstallationChecksSizeAndHashBeforeReplacing() {
        val file = ModelFile("test", 3, 23, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        fun install(content: String) {
            val compressed = ByteArrayOutputStream()
            GZIPOutputStream(compressed).use { it.write(content.toByteArray()) }
            file.install(folder.root, compressed.toByteArray().inputStream()) {}
        }
        install("abc")
        for (bad in listOf("ab", "abd", "abcd")) {
            assertThrows(IOException::class.java) { install(bad) }
            assertEquals("abc", file.path(folder.root).readText())
            assertEquals(listOf("test"), folder.root.list()!!.toList())
        }
    }

    @Test fun languagePacksShareTheDetector() {
        val models = VoiceModels(folder.root)
        assertEquals(37248441 + 1936861, models.downloadSize(VoiceLanguage.ZH))
        models.detector.parentFile!!.mkdirs()
        java.io.RandomAccessFile(models.detector, "rw").use { it.setLength(2204103) }
        assertEquals(33400935, models.downloadSize(VoiceLanguage.EN))
        assertEquals(37248441, models.downloadSize(VoiceLanguage.ZH))
    }
}
