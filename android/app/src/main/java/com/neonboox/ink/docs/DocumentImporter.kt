package com.neonboox.ink.docs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class ImportedAsset(
    val relativePath: String,
    val blockType: String, // image | pdf_page | text_file
    val extractedText: String = "",
    val label: String = "",
)

/**
 * Managed asset importer supporting PDF pages (via Android PdfRenderer),
 * PNG/JPG/WebP images, and plain text/Markdown/CSV/JSON files.
 */
class DocumentImporter(private val context: Context) {
    private val assetsDir: File
        get() = File(context.filesDir, "assets").apply { mkdirs() }

    suspend fun importUri(uri: Uri): Result<List<ImportedAsset>> = withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri) ?: ""
            val name = displayName(uri)
            when {
                mime == "application/pdf" || uri.toString().endsWith(".pdf", ignoreCase = true) -> {
                    importPdf(uri, name)
                }
                mime.startsWith("image/") -> {
                    listOf(importImage(uri, name))
                }
                else -> {
                    listOf(importTextFile(uri, name))
                }
            }
        }
    }

    private fun importPdf(uri: Uri, name: String): List<ImportedAsset> {
        val tempPdf = File(context.cacheDir, "import-${UUID.randomUUID()}.pdf")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempPdf).use { out -> input.copyTo(out) }
        } ?: error("Could not read selected PDF")

        val imported = mutableListOf<ImportedAsset>()
        ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val maxPages = minOf(renderer.pageCount, 12)
                for (i in 0 until maxPages) {
                    renderer.openPage(i).use { page ->
                        val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val filename = "pdf-${UUID.randomUUID()}-p${i + 1}.png"
                        val outFile = File(assetsDir, filename)
                        FileOutputStream(outFile).use { fos ->
                            bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                        }
                        bmp.recycle()
                        imported.add(
                            ImportedAsset(
                                relativePath = "assets/$filename",
                                blockType = "pdf_page",
                                label = "$name · Page ${i + 1} of ${renderer.pageCount}"
                            )
                        )
                    }
                }
            }
        }
        tempPdf.delete()
        return imported
    }

    private fun importImage(uri: Uri, name: String): ImportedAsset {
        val filename = "img-${UUID.randomUUID()}.png"
        val outFile = File(assetsDir, filename)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(outFile).use { out -> input.copyTo(out) }
        } ?: error("Could not read selected image")
        return ImportedAsset(
            relativePath = "assets/$filename",
            blockType = "image",
            label = name
        )
    }

    private fun importTextFile(uri: Uri, name: String): ImportedAsset {
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(65_537)
            var size = 0
            while (size < buffer.size) {
                val count = input.read(buffer, size, buffer.size - size)
                if (count <= 0) break
                size += count
            }
            String(buffer, 0, minOf(size, 65_536), Charsets.UTF_8) +
                if (size == buffer.size) "\n[Additional text omitted]" else ""
        } ?: error("Could not read selected text file")
        val filename = "doc-${UUID.randomUUID()}.txt"
        File(assetsDir, filename).writeText(text)
        return ImportedAsset(
            relativePath = "assets/$filename",
            blockType = "text_file",
            extractedText = text,
            label = name
        )
    }

    private fun displayName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }?.takeIf { it.isNotBlank() } ?: "Imported file"

    suspend fun prepareVisionAttachment(relativePath: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val file = File(context.filesDir, relativePath).canonicalFile
        require(file.parentFile == assetsDir.canonicalFile && file.isFile) { "The attachment file is missing." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        require(largest > 0) { "Could not read the attachment image." }
        var sample = 1
        while (largest / sample > 2400) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("Could not decode the attachment image.")
        try {
            val bytes = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, bytes)) { "Could not encode the attachment image." }
            "image/jpeg" to Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    fun saveGeneratedImageBytes(bytes: ByteArray, prefix: String = "ai-art"): String {
        val filename = "$prefix-${UUID.randomUUID()}.png"
        File(assetsDir, filename).writeBytes(bytes)
        return "assets/$filename"
    }
}
