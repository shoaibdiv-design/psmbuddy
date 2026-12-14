package com.shobi.babuddy

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/** Shrinks a camera photo, turns it upright and stamps store, time and GPS on it. */
object Photos {
    private const val MAX_SIDE = 1280

    fun process(src: File, dest: File, stampLines: List<String>): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, bounds)
            if (bounds.outWidth <= 0) return false
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
            var bmp = BitmapFactory.decodeFile(src.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return false
            val rotation = when (ExifInterface(src.absolutePath)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            val scale = MAX_SIDE.toFloat() / max(bmp.width, bmp.height)
            val m = Matrix()
            if (scale < 1f) m.postScale(scale, scale)
            if (rotation != 0f) m.postRotate(rotation)
            if (!m.isIdentity) {
                val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (turned != bmp) bmp.recycle()
                bmp = turned
            }
            val out = bmp.copy(Bitmap.Config.ARGB_8888, true)
            if (out != bmp) bmp.recycle()
            stamp(out, stampLines)
            dest.parentFile?.mkdirs()
            FileOutputStream(dest).use { out.compress(Bitmap.CompressFormat.JPEG, 78, it) }
            out.recycle()
            src.delete()
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun stamp(bmp: Bitmap, lines: List<String>) {
        if (lines.isEmpty()) return
        val c = Canvas(bmp)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = bmp.width / 30f
        }
        val lineH = text.textSize * 1.35f
        val pad = text.textSize * 0.6f
        val boxH = lineH * lines.size + pad * 2
        val band = Paint().apply { color = Color.argb(150, 0, 0, 0) }
        c.drawRect(0f, bmp.height - boxH, bmp.width.toFloat(), bmp.height.toFloat(), band)
        var y = bmp.height - boxH + pad + text.textSize
        for (line in lines) {
            c.drawText(line, pad, y, text)
            y += lineH
        }
    }
}
