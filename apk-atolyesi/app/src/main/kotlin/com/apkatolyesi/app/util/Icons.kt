package com.apkatolyesi.app.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.apkatolyesi.core.model.IconRenderer
import java.io.ByteArrayOutputStream
import java.io.File

/** Uygulama adının baş harfinden renkli bir ikon çizer. */
object LetterIcon {
    fun initial(name: String): String {
        val first = name.trim().firstOrNull { it.isLetterOrDigit() } ?: 'A'
        return first.uppercase(java.util.Locale.forLanguageTag("tr-TR"))
    }

    fun draw(name: String, color: Int, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), lighten(color, 0.25f), darken(color, 0.15f), Shader.TileMode.CLAMP)
        val radius = size * 0.22f
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), radius, radius, paint)
        paint.shader = null
        paint.color = Color.WHITE
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = size * 0.56f
        val metrics = paint.fontMetrics
        val y = size / 2f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(initial(name), size / 2f, y, paint)
        return bitmap
    }

    private fun lighten(color: Int, amount: Float): Int = Color.rgb(
        (Color.red(color) + (255 - Color.red(color)) * amount).toInt(),
        (Color.green(color) + (255 - Color.green(color)) * amount).toInt(),
        (Color.blue(color) + (255 - Color.blue(color)) * amount).toInt(),
    )

    private fun darken(color: Int, amount: Float): Int = Color.rgb(
        (Color.red(color) * (1 - amount)).toInt(),
        (Color.green(color) * (1 - amount)).toInt(),
        (Color.blue(color) * (1 - amount)).toInt(),
    )
}

/** Bir Bitmap'i istenen boyuta yüksek kaliteyle ölçekleyip PNG üretir. */
class BitmapIconRenderer(private val source: Bitmap) : IconRenderer {
    override fun renderPng(sizePx: Int): ByteArray {
        val scaled = scaleHighQuality(source, sizePx)
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    companion object {
        /** Büyük küçültmelerde yarıya bölerek ölçekler; tek adımlı küçültmedeki tırtıklanmayı önler. */
        fun scaleHighQuality(source: Bitmap, size: Int): Bitmap {
            var current = source
            while (current.width / 2 >= size && current.height / 2 >= size) {
                current = Bitmap.createScaledBitmap(current, current.width / 2, current.height / 2, true)
            }
            return if (current.width == size && current.height == size) current else Bitmap.createScaledBitmap(current, size, size, true)
        }
    }
}

class LetterIconRenderer(private val name: String, private val color: Int) : IconRenderer {
    override fun renderPng(sizePx: Int): ByteArray {
        val bitmap = LetterIcon.draw(name, color, sizePx)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}

object IconFiles {
    /** Projenin ikon çizicisini döndürür: özel ikon varsa o, yoksa baş harf ikonu. */
    fun renderer(iconFile: File, hasCustomIcon: Boolean, name: String, color: Int): IconRenderer {
        if (hasCustomIcon && iconFile.isFile) {
            val bitmap = BitmapFactory.decodeFile(iconFile.absolutePath)
            if (bitmap != null) return BitmapIconRenderer(bitmap)
        }
        return LetterIconRenderer(name, color)
    }

    fun bitmap(iconFile: File, hasCustomIcon: Boolean, name: String, color: Int, size: Int): Bitmap {
        if (hasCustomIcon && iconFile.isFile) {
            BitmapFactory.decodeFile(iconFile.absolutePath)?.let { return BitmapIconRenderer.scaleHighQuality(it, size) }
        }
        return LetterIcon.draw(name, color, size)
    }

    /** Galeriden seçilen büyük görseli belleği taşırmadan okur (en uzun kenar en fazla [maxSize]). */
    fun decodeSampled(bytes: ByteArray, maxSize: Int = 2048): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSize || bounds.outHeight / (sample * 2) >= maxSize) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

/** Play Store görselleri: 512x512 uygulama ikonu ve 1024x500 öne çıkan görsel. */
object StoreGraphics {
    fun appIcon(iconFile: File, hasCustomIcon: Boolean, name: String, color: Int): Bitmap {
        val icon = IconFiles.bitmap(iconFile, hasCustomIcon, name, color, 512)
        // Play Store ikonu tam kare ve opak olmalı; şeffaf alanlar ana renkle doldurulur.
        val result = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(color)
        canvas.drawBitmap(icon, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return result
    }

    fun featureGraphic(iconFile: File, hasCustomIcon: Boolean, name: String, color: Int): Bitmap {
        val width = 1024
        val height = 500
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val dark = Color.rgb(Color.red(color) / 3, Color.green(color) / 3, Color.blue(color) / 3)
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), color, dark, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        // Dekoratif daireler
        paint.color = Color.argb(30, 255, 255, 255)
        canvas.drawCircle(width * 0.85f, height * 0.15f, 220f, paint)
        canvas.drawCircle(width * 0.95f, height * 0.95f, 160f, paint)
        // İkon
        val icon = IconFiles.bitmap(iconFile, hasCustomIcon, name, color, 260)
        val iconLeft = 90f
        val iconTop = (height - 260) / 2f
        paint.color = Color.argb(60, 0, 0, 0)
        canvas.drawRoundRect(RectF(iconLeft + 8, iconTop + 12, iconLeft + 268, iconTop + 272), 58f, 58f, paint)
        canvas.drawBitmap(icon, iconLeft, iconTop, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        // Başlık
        paint.color = Color.WHITE
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val textLeft = iconLeft + 260 + 60
        val maxWidth = width - textLeft - 60
        var textSize = 84f
        paint.textSize = textSize
        while (paint.measureText(name) > maxWidth && textSize > 36f) {
            textSize -= 4f
            paint.textSize = textSize
        }
        var title = name
        while (paint.measureText(title) > maxWidth && title.length > 1) title = title.dropLast(1)
        if (title != name) title = title.dropLast(1) + "…"
        val metrics = paint.fontMetrics
        canvas.drawText(title, textLeft, height / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
        return bitmap
    }

    fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
