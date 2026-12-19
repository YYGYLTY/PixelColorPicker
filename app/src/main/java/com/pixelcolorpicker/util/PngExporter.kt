package com.pixelcolorpicker.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.pixelcolorpicker.image.BitmapLoader
import java.io.OutputStream

/** PNG 导出工具。导出的必须是真正的 W×H PNG（不放大）。 */
object PngExporter {

    /**
     * 将像素数组导出为 PNG 文件。
     *
     * @param scale 整数倍放大（最近邻，默认 1 不放大）。放大后像素方块保持锐利，
     *              避免相册 / 查看器把小图放大时做平滑导致发糊。
     * @param withGrid true 时把网格线一起导出（用户开着网格显示时）。
     *              倍率太小看不见线会自动抬高（见 [GridExport]，长边封顶）；
     *              false 时导出与旧版逐像素一致。
     * @return 保存成功返回文件的 Uri，失败返回 null。
     */
    fun exportPng(
        context: Context,
        pixels: IntArray,
        width: Int,
        height: Int,
        fileName: String,
        scale: Int = 1,
        withGrid: Boolean = false,
    ): Uri? {
        val effectiveScale = if (withGrid) {
            GridExport.exportScale(scale, width, height)
        } else {
            scale.coerceAtLeast(1)
        }
        var bitmap = BitmapLoader.toBitmap(pixels, width, height)
        if (effectiveScale > 1) {
            val scaled = try {
                Bitmap.createScaledBitmap(
                    bitmap, width * effectiveScale, height * effectiveScale, false,
                )
            } catch (t: Throwable) {
                null
            }
            if (scaled != null && scaled !== bitmap) {
                bitmap.recycle()
                bitmap = scaled
            }
        }
        if (withGrid) {
            // 放大失败退回原图时按实际位图尺寸反推每格像素，保证线位仍对齐格边界
            val cellPx = if (width > 0) bitmap.width / width else effectiveScale
            drawGridLines(bitmap, width, height, cellPx.coerceAtLeast(1))
        }
        return try {
            saveBitmapToGallery(context, bitmap, fileName)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * 在已放大的位图上画网格线：每格边界一条，黑线 alpha 与展示框一致。
     * 999×999 时约 2000 条线，Canvas 直线绘制成本可忽略。
     * 透明区域上也会留下半透明黑线，在相册里能看出格子范围。
     */
    private fun drawGridLines(bitmap: Bitmap, gridW: Int, gridH: Int, cellPx: Int) {
        if (gridW < 1 || gridH < 1 || cellPx < 1) return
        val thickness = GridExport.lineThickness(cellPx)
        val paint = Paint().apply {
            color = Color.BLACK
            alpha = (GridExport.LINE_ALPHA * 255).toInt().coerceIn(0, 255)
            strokeWidth = thickness.toFloat()
            style = Paint.Style.STROKE
            isAntiAlias = false
        }
        val canvas = Canvas(bitmap)
        val wPx = bitmap.width.toFloat()
        val hPx = bitmap.height.toFloat()
        for (x in GridExport.lineCenters(gridW, cellPx, thickness)) {
            canvas.drawLine(x, 0f, x, hPx, paint)
        }
        for (y in GridExport.lineCenters(gridH, cellPx, thickness)) {
            canvas.drawLine(0f, y, wPx, y, paint)
        }
    }

    private fun saveBitmapToGallery(context: Context, bitmap: Bitmap, fileName: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PixelColorPicker")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val uri = try {
            resolver.insert(collection, values)
        } catch (t: Throwable) {
            null
        } ?: return null

        return try {
            resolver.openOutputStream(uri)?.use { output: OutputStream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw IllegalStateException("PNG 压缩失败")
                }
            } ?: throw IllegalStateException("无法打开输出流")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }
}