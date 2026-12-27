package com.rockomnadzor.volume

import android.graphics.Bitmap

/** Снимок экрана под ползунком: чёткий для преломления и размытый для матового стекла. Нигде не сохраняется. */
class Glass(val sharp: Bitmap, val soft: Bitmap) {
    companion object {
        fun from(screen: Bitmap): Glass {
            val sharp = screen.copy(Bitmap.Config.ARGB_8888, false)
            val small = Bitmap.createScaledBitmap(sharp, sharp.width / 8, sharp.height / 8, true)
            return Glass(sharp, blur(blur(small, 3), 3))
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
