package com.example.studentplanner

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** A model the user can download to run on the phone. Open licence, no sign-in needed to download. */
enum class LocalModel(val label: String, val file: String, val url: String, val mb: Int, val note: String) {
    Qwen("Qwen2.5 1.5B", "qwen2.5-1.5b.litertlm",
        "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        1598, "Smaller and faster. Needs about 4 GB of RAM."),
    Gemma("Gemma 4 E2B", "gemma-4-e2b.litertlm",
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        2482, "Better answers. Needs about 6 GB of RAM."),
}

/** Downloading and running the on-device model. Nothing here touches the network except the download itself. */
object Local {
    var progress by mutableStateOf<Map<LocalModel, Int>>(emptyMap())   // percent, while downloading
    var failure by mutableStateOf("")
    var app: Context? = null
    @Volatile private var cancelled = false
    private var engine: Engine? = null
    private var engineFile: String? = null

    fun file(context: Context, model: LocalModel) = File(context.filesDir, "models/${model.file}")
    fun has(context: Context, model: LocalModel) = file(context, model).length() > model.mb * 900_000L

    fun cancel() { cancelled = true }

    /** Blocking. Resumes a partial download if one is there, so a dropped connection does not start over. */
    fun download(context: Context, model: LocalModel) {
        cancelled = false; failure = ""
        val target = file(context, model).also { it.parentFile!!.mkdirs() }
        val part = File(target.path + ".part")
        try {
            var have = part.length()
            val need = model.mb * 1_000_000L - have + 300_000_000L
            if (target.parentFile!!.usableSpace < need) throw AiError("Not enough free storage. ${model.label} needs about ${"%.1f".format(need / 1e9)} GB free; free some space and try again.")
            val connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 60_000
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            if (connection.responseCode == 200) have = 0 // server ignored the range: start over
            else if (connection.responseCode != 206) throw AiError("The download failed (error ${connection.responseCode}).")
            val total = have + connection.contentLengthLong
            connection.inputStream.use { input ->
                java.io.FileOutputStream(part, have > 0).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    var last = -1
                    while (true) {
                        if (cancelled) throw AiError("Download paused. Start it again to continue.")
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n); have += n
                        val percent = (have * 100 / total).toInt()
                        if (percent != last) { last = percent; progress = progress + (model to percent) }
                    }
                }
            }
            if (part.length() != total) throw AiError("The download was cut short. Start it again to continue.")
            part.renameTo(target)
        } catch (e: AiError) {
            failure = e.message.orEmpty()
        } catch (e: Exception) {
            failure = "The download stopped (${e.message ?: "connection lost"}). Start it again to continue."
        } finally {
            progress = progress - model
        }
    }

    fun delete(context: Context, model: LocalModel) {
        close()
        file(context, model).delete(); File(file(context, model).path + ".part").delete()
    }

    private fun close() { engine?.close(); engine = null; engineFile = null }

    /** Blocking and slow on a phone: run off the main thread. Pictures are read as text first, since this model gets text only. */
    @Synchronized
    fun ask(context: Context, model: LocalModel, system: String, messages: List<AiMessage>): String {
        if (!has(context, model)) throw AiError("Download ${model.label} first (Settings > AI > On this phone).")
        if (engineFile != model.file) {
            close()
            try {
                engine = Engine(EngineConfig(modelPath = file(context, model).path, backend = Backend.CPU(), cacheDir = context.cacheDir.path))
                    .also { it.initialize() }
                engineFile = model.file
            } catch (e: Throwable) {
                close()
                throw AiError("The model could not start on this phone (${e.message ?: e.javaClass.simpleName}). It may need more memory than this phone has free.")
            }
        }
        val turns = Ocr.convert(messages)
        val last = turns.last()
        val config = ConversationConfig(
            systemInstruction = Contents.of(system),
            initialMessages = turns.dropLast(1).map { if (it.fromUser) Message.user(it.text) else Message.model(it.text) },
        )
        try {
            engine!!.createConversation(config).use { return it.sendMessage(last.text).toString() }
        } catch (e: Throwable) {
            throw AiError("The on-device model failed (${e.message ?: e.javaClass.simpleName}).")
        }
    }
}
