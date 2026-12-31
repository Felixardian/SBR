package com.sbr.nativeapp

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream
import kotlin.math.*

/** Read only the indexed SBR1 chunks required for this map. Paths and inflated
 * data are short-lived. The UI gets a bounded bitmap, never 2,592 vector tiles. */
object Earth {
    private val cache = LruCache<Key, Bitmap>(2)
    @Synchronized fun clear() = cache.evictAll()
    data class Key(val width: Int, val height: Int, val latitude: Double?, val longitude: Double?, val night: Boolean)
    @Synchronized fun image(assets: AssetManager, key: Key): Bitmap {
        cache.get(key)?.let { return it }
        val w = key.width.coerceIn(1, 1200)
        val h = (key.height * w / key.width.coerceAtLeast(1)).coerceIn(1, 640)
        val regional = key.latitude != null && key.longitude != null
        val lat = if (regional) key.latitude else 12.0
        val lon = if (regional) key.longitude else 10.0
        val sy = if (regional) h / 1.55 else w / 365.0
        val sx = sy * if (regional) max(.32, cos(Math.toRadians(lat))) else 1.0
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val palette = if (key.night) listOf(Color(0xff356355), Color(0xff1a405d), Color(0xff4d8774))
                      else listOf(Color(0xffb3e4d1), Color(0xffaed6f9), Color(0xff72bfab))
        val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(palette[1].toArgb())
        val data = assets.open("earth.sbr").use { it.readBytes() }
        val index = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        require(index.getInt(0) == 0x31524253)
        fun tile(id: Int, west: Double, south: Double, span: Double) {
            val a = index.getInt(4 + id*4)
            val b = index.getInt(8 + id*4)
            if (a == b) return
            val raw = InflaterInputStream(data.inputStream(a,b-a)).use { it.readBytes() }
            val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            fun read() = buf.short.toInt() and 65535
            val scaleX = (sx*span/65535).toFloat()
            val scaleY = (sy*span/65535).toFloat()
            val left = (w*.5 + (west-lon)*sx).toFloat()
            val bottom = (h*.5 - (south-lat)*sy).toFloat()
            for (color in palette) {
                val path = Path().apply { fillType = Path.FillType.EVEN_ODD }
                repeat(buf.int) {
                    repeat(read()) {
                        repeat(read()) { vertex ->
                            val x = left + scaleX*read()
                            val y = bottom - scaleY*read()
                            if (vertex == 0) path.moveTo(x,y) else path.lineTo(x,y)
                        }
                        path.close()
                    }
                }
                ink.color = color.toArgb()
                canvas.drawPath(path,ink)
            }
            require(!buf.hasRemaining())
        }
        if (regional) {
            val dy=h/(2*sy)
            val dx=w/(2*sx)
            fun row(deg: Double) = floor((deg+90)/5).toInt().coerceIn(0,35)
            fun col(deg: Double) = floor((deg+180)/5).toInt()
            for (y in row(lat-dy)..row(lat+dy)) for (x in col(lon-dx)..col(lon+dx))
                tile(1 + 72*y + Math.floorMod(x,72), x*5.0-180, y*5.0-90, 5.0)
        } else {
            tile(0,-180.0,-90.0,360.0)
            tile(0,180.0,-90.0,360.0)
        }
        cache.put(key, bitmap)
        return bitmap
    }
}
