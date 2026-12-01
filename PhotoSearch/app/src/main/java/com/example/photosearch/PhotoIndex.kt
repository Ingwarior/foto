package com.example.photosearch

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

data class Photo(val id: Long, val name: String) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
}

/** Індекс "фото -> мітки з ймовірністю", зберігається у файлі index.tsv. */
class PhotoIndex(private val ctx: Context) {
    private val file = File(ctx.filesDir, "index.tsv")
    private val labels = HashMap<Long, Map<String, Float>>()

    init {
        if (file.exists()) file.forEachLine { line ->
            val p = line.split('\t')
            val id = p[0].toLongOrNull() ?: return@forEachLine
            labels[id] = p.drop(1).mapNotNull {
                val kv = it.split('|')
                if (kv.size == 2) kv[0] to (kv[1].toFloatOrNull() ?: 0f) else null
            }.toMap()
        }
    }

    private fun save() = file.writeText(labels.entries.joinToString("\n") { (id, m) ->
        id.toString() + m.entries.joinToString("") { "\t${it.key.replace('|', ' ')}|${it.value}" }
    })

    suspend fun queryPhotos(): List<Photo> = withContext(Dispatchers.IO) {
        val out = ArrayList<Photo>()
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME),
            null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c ->
            while (c.moveToNext()) out.add(Photo(c.getLong(0), c.getString(1) ?: ""))
        }
        out
    }

    /** Розпізнає лише нові фото; прогрес повертає через onProgress(зроблено, усього). */
    suspend fun indexNew(photos: List<Photo>, onProgress: (Int, Int) -> Unit) {
        val todo = photos.filter { it.id !in labels }
        if (todo.isEmpty()) return
        val labeler = ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()
        )
        todo.forEachIndexed { i, p ->
            try {
                val bmp = withContext(Dispatchers.IO) {
                    ctx.contentResolver.loadThumbnail(p.uri, Size(384, 384), null)
                }
                val res = labeler.process(InputImage.fromBitmap(bmp, 0)).await()
                labels[p.id] = res.associate { it.text.lowercase() to it.confidence }
            } catch (e: Exception) {
                labels[p.id] = emptyMap()
            }
            if (i % 50 == 0) save()
            onProgress(i + 1, todo.size)
        }
        save()
        labeler.close()
    }

    /** Українські слова -> англійські (офлайн-модель, ~30 МБ, завантажується один раз). */
    suspend fun toEnglish(words: List<String>): List<String> {
        fun ascii(w: String) = w.all { it.code < 128 }
        if (words.all(::ascii)) return words
        val tr = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.UKRAINIAN)
                .setTargetLanguage(TranslateLanguage.ENGLISH).build()
        )
        try {
            tr.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            return words.map { if (ascii(it)) it else tr.translate(it).await().lowercase() }
        } finally { tr.close() }
    }

    /** Усі слова мають знайтися (в мітках або в назві файлу); сортування за впевненістю. */
    fun search(en: List<String>, orig: List<String>, photos: List<Photo>): List<Photo> =
        photos.mapNotNull { p ->
            val m = labels[p.id] ?: emptyMap()
            var score = 0f
            for ((i, w) in en.withIndex()) {
                val best = m.filter { (l, _) -> l.contains(w) || (l.length >= 3 && w.contains(l)) }
                    .maxOfOrNull { it.value }
                    ?: (if (p.name.lowercase().contains(orig[i])) 0.5f else return@mapNotNull null)
                score += best
            }
            p to score
        }.sortedByDescending { it.second }.map { it.first }
}
