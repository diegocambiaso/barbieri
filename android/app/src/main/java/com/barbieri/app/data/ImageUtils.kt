package com.barbieri.app.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

object ImageUtils {
    private const val MAX_DIMENSION = 1024

    fun normalizePhotoFile(
        context: Context,
        sourcePath: String,
        mirrorHorizontally: Boolean = false
    ): File {
        val rawBitmap = decodeSampledBitmap(sourcePath, 1600)
            ?: throw IllegalStateException("No se pudo leer la fotografía seleccionada.")
        val exifOrientation = runCatching {
            ExifInterface(sourcePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val transformed = applyOrientation(rawBitmap, exifOrientation, mirrorHorizontally)
        val resized = resizeKeepingAspect(transformed, MAX_DIMENSION)
        val dir = File(context.filesDir, "history").apply { mkdirs() }
        val outFile = File(dir, "selfie_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { fos ->
            resized.compress(Bitmap.CompressFormat.JPEG, 88, fos)
        }
        if (resized !== transformed) resized.recycle()
        if (transformed !== rawBitmap) transformed.recycle()
        rawBitmap.recycle()
        return outFile
    }

    fun normalizeContentUri(context: Context, uri: Uri): File {
        val temp = File(context.cacheDir, "import_${System.currentTimeMillis()}.jpg")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("No se pudo abrir la imagen desde la galería.")
        val normalized = normalizePhotoFile(context, temp.absolutePath, mirrorHorizontally = false)
        runCatching { temp.delete() }
        return normalized
    }

    fun fileToBase64Jpeg(file: File): String {
        val bitmap = decodeSampledBitmap(file.absolutePath, MAX_DIMENSION)
            ?: throw IllegalStateException("No se pudo procesar la foto guardada.")
        val resized = resizeKeepingAspect(bitmap, MAX_DIMENSION)
        val out = ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, 86, out)
        if (resized !== bitmap) resized.recycle()
        bitmap.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun saveBase64Image(context: Context, base64: String, mimeType: String, prefix: String): File {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        val ext = if (mimeType.contains("png", ignoreCase = true)) "png" else "jpg"
        val dir = File(context.filesDir, "history").apply { mkdirs() }
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
        file.writeBytes(bytes)
        return file
    }

    fun saveToDeviceGallery(context: Context, sourceFile: File, displayNamePrefix: String): Uri? {
        val isPng = sourceFile.extension.equals("png", ignoreCase = true)
        val mime = if (isPng) "image/png" else "image/jpeg"
        val ext = if (isPng) "png" else "jpg"
        val fileName = "${displayNamePrefix}_${System.currentTimeMillis()}.$ext"

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Barbieri")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { out ->
            sourceFile.inputStream().use { input -> input.copyTo(out) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return uri
    }

    fun shareImageFile(context: Context, file: File, text: String? = null) {
        val shareDir = File(context.cacheDir, "shared").apply { mkdirs() }
        val shareCopy = File(shareDir, "barbieri_share_${System.currentTimeMillis()}.${file.extension.ifBlank { "jpg" }}")
        file.copyTo(shareCopy, overwrite = true)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            shareCopy
        )
        val mime = if (shareCopy.extension.equals("png", ignoreCase = true)) "image/png" else "image/jpeg"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            if (!text.isNullOrBlank()) {
                putExtra(Intent.EXTRA_TEXT, text)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Compartir resultado de Barbieri"))
    }

    fun renderBarberCardPng(
        context: Context,
        resultImagePath: String,
        spec: BarberSpec
    ): File {
        val width = 1080
        val height = 1660
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Editorial dark charcoal background
        canvas.drawColor(Color.parseColor("#11100F"))

        val bronze = Color.parseColor("#C9A25B")
        val ivory = Color.parseColor("#EFECE6")
        val taupe = Color.parseColor("#A69F95")
        val ruleColor = Color.parseColor("#312D29")
        val cardBg = Color.parseColor("#1B1917")

        val pad = 64f
        val linePaint = Paint().apply {
            color = ruleColor
            strokeWidth = 2f
        }
        val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ivory
            textSize = 58f
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        val bronzePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bronze
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val headingPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ivory
            textSize = 40f
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ivory
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val mutedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = taupe
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        // Header
        canvas.drawText("Barbieri", pad, 108f, brandPaint)
        canvas.drawText("Ficha para el barbero", width - pad - mutedPaint.measureText("Ficha para el barbero"), 102f, mutedPaint)
        canvas.drawLine(pad, 134f, width - pad, 134f, linePaint)

        // Photo area (center cropped 3:4 portrait)
        val photoTop = 166f
        val photoWidth = width - pad * 2
        val photoHeight = 820f
        val photoRect = RectF(pad, photoTop, pad + photoWidth, photoTop + photoHeight)

        val photoCardPaint = Paint().apply { color = cardBg }
        canvas.drawRect(photoRect, photoCardPaint)

        val resultBitmap = decodeSampledBitmap(resultImagePath, 1080)
        if (resultBitmap != null) {
            val scale = max(photoRect.width() / resultBitmap.width, photoRect.height() / resultBitmap.height)
            val scaledW = resultBitmap.width * scale
            val scaledH = resultBitmap.height * scale
            val left = photoRect.left + (photoRect.width() - scaledW) / 2f
            val top = photoRect.top + (photoRect.height() - scaledH) / 2.6f
            canvas.save()
            canvas.clipRect(photoRect)
            canvas.drawBitmap(resultBitmap, null, RectF(left, top, left + scaledW, top + scaledH), Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
            resultBitmap.recycle()
        }

        val borderPaint = Paint().apply {
            style = Paint.Style.STROKE
            color = bronze
            strokeWidth = 2f
        }
        canvas.drawRect(photoRect, borderPaint)

        // Text block
        var y = photoTop + photoHeight + 66f
        canvas.drawText(spec.title, pad, y, headingPaint)
        y += 44f
        canvas.drawText(
            "Fade: ${spec.fadeLabel}   ·   Largo: ${spec.topLengthLabel}   ·   Tono: ${spec.hairColorLabel}",
            pad,
            y,
            bronzePaint
        )
        y += 32f
        canvas.drawLine(pad, y, width - pad, y, linePaint)
        y += 38f

        val textWidth = (width - pad * 2).toInt()
        y = drawWrappedText(canvas, "Guía técnica", mutedPaint, pad, y, textWidth) + 6f
        y = drawWrappedText(canvas, spec.guardSuggestion, bodyPaint, pad, y, textWidth) + 28f

        if (spec.stylingTip.isNotBlank()) {
            y = drawWrappedText(canvas, "Peinado y acabado", mutedPaint, pad, y, textWidth) + 6f
            y = drawWrappedText(canvas, spec.stylingTip, bodyPaint, pad, y, textWidth) + 28f
        }

        y = drawWrappedText(canvas, "Mantenimiento sugerido: ${spec.maintenance}", mutedPaint, pad, y, textWidth) + 18f

        if (spec.notes.isNotEmpty()) {
            val notesText = spec.notes.joinToString("\n") { "• $it" }
            drawWrappedText(canvas, notesText, bodyPaint, pad, y, textWidth)
        }

        val shareDir = File(context.cacheDir, "shared").apply { mkdirs() }
        val outFile = File(shareDir, "barbieri_ficha_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
        }
        bitmap.recycle()
        return outFile
    }

    private fun drawWrappedText(
        canvas: Canvas,
        text: String,
        paint: TextPaint,
        x: Float,
        y: Float,
        width: Int
    ): Float {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.15f)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        return y + layout.height
    }

    private fun decodeSampledBitmap(path: String, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxSize * 2 || bounds.outHeight / sampleSize > maxSize * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeFile(path, opts)
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int, mirrorHorizontally: Boolean): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        if (mirrorHorizontally) {
            matrix.postScale(-1f, 1f)
        }
        if (matrix.isIdentity) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun resizeKeepingAspect(bitmap: Bitmap, maxDim: Int): Bitmap {
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= maxDim) return bitmap
        val ratio = min(maxDim.toFloat() / bitmap.width, maxDim.toFloat() / bitmap.height)
        val newW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val newH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }
}
