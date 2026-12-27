package com.rockomnadzor.control

import android.graphics.Bitmap
import java.io.File
import java.nio.ByteBuffer

/** Снимок экрана под панелью: слабое размытие для преломления в плитках и сильное для фона. */
class Glass(val sharp: Bitmap, val soft: Bitmap, val width: Int, val height: Int) {
    companion object {
        /** Читает несжатый вывод screencap: заголовок 12 или 16 байт, дальше пиксели RGBA. */
        fun read(file: File): Glass {
            val bytes = file.readBytes()
            val head = ByteBuffer.wrap(bytes, 0, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val width = head.int
            val height = head.int
            require(width in 1..10000 && height in 1..10000)
            val offset = bytes.size - width * height * 4
            require(offset == 12 || offset == 16)
            val screen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            screen.copyPixelsFromBuffer(ByteBuffer.wrap(bytes, offset, bytes.size - offset).slice())
            val middle = Bitmap.createScaledBitmap(screen, width / 6, height / 6, true)
            val small = Bitmap.createScaledBitmap(middle, width / 16, height / 16, true)
            return Glass(blur(middle, 2), blur(blur(small, 3), 3), width, height)
        }

        /** Обычное размытие в два прохода: по строкам и по столбцам. */
        private fun blur(source: Bitmap, radius: Int): Bitmap {
            val w = source.width
            val h = source.height
            var from = IntArray(w * h)
            var to = IntArray(w * h)
            source.getPixels(from, 0, w, 0, 0, w, h)
            for (vertical in listOf(false, true)) {
                for (y in 0 until h) for (x in 0 until w) {
                    var r = 0
                    var g = 0
                    var b = 0
                    for (i in -radius..radius) {
                        val c = if (vertical) from[(y + i).coerceIn(0, h - 1) * w + x]
                        else from[y * w + (x + i).coerceIn(0, w - 1)]
                        r += c shr 16 and 255
                        g += c shr 8 and 255
                        b += c and 255
                    }
                    val n = radius * 2 + 1
                    to[y * w + x] = (255 shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
                }
                from = to.also { to = from }
            }
            return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
        }
    }
}
