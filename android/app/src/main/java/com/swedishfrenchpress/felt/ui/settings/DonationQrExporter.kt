package com.swedishfrenchpress.felt.ui.settings

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.swedishfrenchpress.felt.Views.Components.QrBox
import com.swedishfrenchpress.felt.Views.Components.QrCode
import com.swedishfrenchpress.felt.Views.Components.qrBitMatrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Renders a donation QR code in felt's cell style onto an opaque white PNG
 * and saves it to the user's Pictures library (Pictures/felt).
 */
object DonationQrExporter {
    const val EXPORT_SIZE_PX = 1024
    const val EXPORT_PADDING_PX = 96

    fun renderBitmap(
        payload: String,
        sizePx: Int = EXPORT_SIZE_PX,
        paddingPx: Int = EXPORT_PADDING_PX,
    ): Bitmap {
        val code = QrCode(qrBitMatrix(payload))
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val qrSide = (sizePx - 2 * paddingPx).toFloat()
        val pitch = qrSide / code.count
        val origin = paddingPx.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }

        fun Path.addBox(box: QrBox) {
            val left = origin + box.left * pitch
            val top = origin + box.top * pitch
            val radius = box.corner * pitch
            addRoundRect(
                RectF(left, top, left + box.width * pitch, top + box.height * pitch),
                radius,
                radius,
                Path.Direction.CW,
            )
        }

        val cellsPath = Path()
        code.cells { 0f }.forEach { cellsPath.addBox(it) }
        canvas.drawPath(cellsPath, paint)

        val ringsPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
        code.finderRings().forEach { ringsPath.addBox(it) }
        canvas.drawPath(ringsPath, paint)

        val solidsPath = Path()
        code.solids().forEach { solidsPath.addBox(it) }
        canvas.drawPath(solidsPath, paint)

        return bitmap
    }

    fun renderPngBytes(payload: String): ByteArray {
        val bitmap = renderBitmap(payload)
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        bitmap.recycle()
        return output.toByteArray()
    }

    fun saveToGallery(context: Context, option: DonationOption): Boolean = runCatching {
        val pngBytes = renderPngBytes(option.qrPayload)
        val fileName = "felt-donate-${option.id}.png"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/felt")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            try {
                resolver.openOutputStream(uri)?.use { stream ->
                    stream.write(pngBytes)
                } ?: run {
                    resolver.delete(uri, null, null)
                    return@runCatching false
                }
                val finished = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, finished, null, null)
                true
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val dir = File(context.cacheDir, "qr").apply { mkdirs() }
            val file = File(dir, fileName)
            FileOutputStream(file).use { it.write(pngBytes) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Save QR code").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }
    }.getOrDefault(false)
}
