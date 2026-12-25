package com.example.studentplanner

import android.graphics.BitmapFactory
import android.util.Base64
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/** How pictures and PDF pages reach the model. */
enum class Reading { Auto, Ocr, Images }

/**
 * Reads text out of pictures on the phone (no internet, nothing uploaded), so any model can be used,
 * including ones that cannot see images. Lines are put back into rows, with " | " between columns,
 * so a timetable grid stays readable as text.
 */
object Ocr {
    private val cache = HashMap<String, String>()
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Blocking: call it off the main thread. [pages] are base64 JPEGs. */
    fun read(pages: List<String>): String = pages.mapIndexed { index, data ->
        val text = cache.getOrPut("${data.length}:${data.hashCode()}") { page(data) }
        if (pages.size > 1) "Page ${index + 1}:\n$text" else text
    }.joinToString("\n\n").trim()

    /** Messages with pictures become plain text messages. */
    fun convert(messages: List<AiMessage>): List<AiMessage> = messages.map { message ->
        if (message.images.isEmpty()) return@map message
        val text = read(message.images)
        if (text.isBlank()) throw AiError("No text could be read from the file on this phone. Try a clearer picture, or set Settings > AI > Reading files to \"Send the pictures\".")
        message.copy(
            images = emptyList(),
            text = "The attached file was read on my phone (OCR), so this is its text. Rows keep their order and \" | \" separates columns. " +
                "OCR can misread words, so use judgement.\n\n$text\n\n${message.text}",
        )
    }

    private fun page(data: String): String {
        val bytes = Base64.decode(data, Base64.NO_WRAP)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return ""
        try {
            val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 90, TimeUnit.SECONDS)
            val lines = result.textBlocks.flatMap { it.lines }.filter { it.boundingBox != null }.sortedBy { it.boundingBox!!.centerY() }
            val rows = mutableListOf<MutableList<com.google.mlkit.vision.text.Text.Line>>()
            for (line in lines) {
                val box = line.boundingBox!!
                val row = rows.lastOrNull()
                val rowBox = row?.first()?.boundingBox
                // Same row when the centres are within about half a line of each other.
                if (row != null && rowBox != null && kotlin.math.abs(box.centerY() - rowBox.centerY()) < 0.6f * maxOf(box.height(), rowBox.height())) row += line
                else rows += mutableListOf(line)
            }
            return rows.joinToString("\n") { row ->
                val sorted = row.sortedBy { it.boundingBox!!.left }
                buildString {
                    sorted.forEachIndexed { i, line ->
                        if (i > 0) {
                            val gap = line.boundingBox!!.left - sorted[i - 1].boundingBox!!.right
                            append(if (gap > line.boundingBox!!.height() * 1.5f) " | " else " ")
                        }
                        append(line.text.replace('\n', ' '))
                    }
                }
            }
        } finally {
            bitmap.recycle()
        }
    }
}
