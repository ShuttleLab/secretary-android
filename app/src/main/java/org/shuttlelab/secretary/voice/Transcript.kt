package org.shuttlelab.secretary.voice

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 已确认的词保留，未确认的两段每次整体替换，结束时只取定稿。
 * EN: Keep committed words, replace the complete preview on each update, finalize without partials.
 */
internal class Transcript {
    @Serializable
    private data class Word(val text: String, val join: Boolean = false)

    @Serializable
    private data class Event(
        val type: String,
        val words: List<Word> = emptyList(),
        val open: List<Word> = emptyList(),
        val tail: List<Word> = emptyList(),
    )

    private val committed = StringBuilder()
    private var preview = ""

    private fun StringBuilder.appendWords(words: List<Word>) {
        for (word in words) {
            if (isNotEmpty() && !word.join) append(' ')
            append(word.text)
        }
    }

    fun apply(events: String, finished: Boolean = false): String {
        for (event in json.decodeFromString<List<Event>>(events)) {
            when (event.type) {
                "commit", "replace" -> {
                    if (event.type == "replace") committed.clear()
                    committed.appendWords(event.words)
                    preview = committed.toString()
                }
                "partial" -> preview = buildString {
                    append(committed)
                    appendWords(event.open)
                    appendWords(event.tail)
                }
            }
        }
        return if (finished) committed.toString().trim() else preview
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

internal fun appendDictation(draft: String, text: String): String {
    if (text.isBlank()) return draft
    val space = draft.lastOrNull()?.let { it.isAsciiWord() || it in ".,!?:;" } == true &&
        text.first().isAsciiWord()
    return draft + (if (space) " " else "") + text
}

private fun Char.isAsciiWord() = code < 128 && isLetterOrDigit()
