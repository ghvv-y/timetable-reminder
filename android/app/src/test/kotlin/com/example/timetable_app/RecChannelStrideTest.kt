package com.example.timetable_app

import com.example.timetable_app.ocr.GridCutter
import com.example.timetable_app.ocr.OcrEngine
import com.example.timetable_app.ocr.OcrImage
import org.junit.Test
import java.io.File

/** 回归测试：验证 runRec 的 NCHW 通道步长（w<320 时不能错位） */
class RecChannelStrideTest {
    private fun asset(name: String): String {
        for (c in listOf("src/main/assets/ocr/$name",
            "android/app/src/main/assets/ocr/$name",
            "D:\\ruanjian\\TimetableApp\\android\\app\\src\\main\\assets\\ocr\\$name")) {
            if (File(c).exists()) return c
        }
        error("找不到 $name")
    }

    private fun loadImage(): OcrImage {
        File("src/test/resources/timetable.ppm").inputStream().use { input ->
            fun token(): String {
                val sb = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b == -1) break
                    val ch = b.toChar()
                    if (ch == '#') { while (input.read() != '\n'.code) {}; continue }
                    if (ch.isWhitespace()) { if (sb.isNotEmpty()) break } else sb.append(ch)
                }
                return sb.toString()
            }
            require(token() == "P6")
            val w = token().toInt(); val h = token().toInt(); token()
            val buf = ByteArray(w * h * 3)
            var off = 0
            while (off < buf.size) { val n = input.read(buf, off, buf.size - off); if (n <= 0) break; off += n }
            val px = IntArray(w * h)
            for (i in px.indices) {
                px[i] = ((buf[i*3].toInt() and 0xFF) shl 16) or ((buf[i*3+1].toInt() and 0xFF) shl 8) or (buf[i*3+2].toInt() and 0xFF)
            }
            return OcrImage(w, h, px)
        }
    }

    @Test
    fun probe() {
        OcrEngine(asset("ch_PP-OCRv3_det_infer.onnx"),
            asset("ch_PP-OCRv3_rec_infer.onnx")).use { engine ->
            val image = loadImage()
            val grid = GridCutter.find(image)
            val ys = grid.ys
            val xs = grid.xs
            // 时间格 1 整格（含"第(08:50-09:35)"）
            val cell = image.crop(xs[0] + 2, ys[1] + 2, xs[1] - 1, ys[2] - 1)
            val gray = cell.toGray()
            val h = cell.height; val w = cell.width
            // 用墨迹投影找行带
            val rows = IntArray(h) { y -> (0 until w).count { x -> gray[y * w + x] < 180 } }
            var y0 = -1; var y1 = -1
            for (y in 0 until h) { if (rows[y] > 2) { if (y0 < 0) y0 = y; y1 = y } }
            println("行带: $y0..$y1")
            val band = cell.crop(0, (y0 - 10).coerceAtLeast(0), w, (y1 + 10).coerceAtMost(h))
            // 整宽裁（通常被压到 320）
            println("宽裁 ${band.width}x${band.height} ratio=${band.width.toDouble()/band.height} -> [${engine.runRec(band).trim()}]")
            // 只取前 1/3 宽（ratio 变小，w<320）
            val narrow = cell.crop(0, (y0 - 10).coerceAtLeast(0), (w / 3), (y1 + 10).coerceAtMost(h))
            val narrowText = engine.runRec(narrow).trim()
            println("窄裁 ${narrow.width}x${narrow.height} ratio=${narrow.width.toDouble()/narrow.height} -> [$narrowText]")
            val narrow2 = cell.crop(0, (y0 - 10).coerceAtLeast(0), (w / 2), (y1 + 10).coerceAtMost(h))
            val narrow2Text = engine.runRec(narrow2).trim()
            println("半宽 ${narrow2.width}x${narrow2.height} ratio=${narrow2.width.toDouble()/narrow2.height} -> [$narrow2Text]")

            // 回归断言：宽度压到 320 以下的行（w<320）以前通道步长错位，
            // runRec 直接返回空串；修好后应能识别出时间数字。
            org.junit.Assert.assertTrue(
                "窄行应该能识别出文字，实际为空", narrowText.isNotEmpty()
            )
            org.junit.Assert.assertTrue(
                "窄行应识别出 08:50", narrowText.contains("08:50")
            )
            org.junit.Assert.assertTrue(
                "半宽行应识别出 08:50", narrow2Text.contains("08:50")
            )
        }
    }
}
