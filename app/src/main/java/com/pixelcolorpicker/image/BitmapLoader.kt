package com.pixelcolorpicker.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.pixelcolorpicker.ui.PickerMapping
import com.pixelcolorpicker.util.DebugLog
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min

/**
 * 图片加载与处理工具。
 *
 * 关键点：
 *  - 内存安全：先读取图片尺寸，再按目标大小做 inSampleSize 采样，避免大图 OOM。
 *  - EXIF：根据方向信息旋转，保证显示方向正确。
 */
object BitmapLoader {

    /** 主流程加载时的最大边长（用于采样）。取色器不走这个上限，见 [loadPickerImage]。 */
    private const val MAX_LOAD_EDGE = 2048

    /**
     * 取色器显示位图上限：边长 8192、总像素 2400 万（ARGB_8888 约 96MB）。
     * 常规照片（≤2400 万像素）全分辨率解码，采样读到的就是原图像素；
     * 超过上限才降采样显示，并用 BitmapRegionDecoder 按原图坐标精确采样。
     * EXIF 旋转需要再复制一份位图，峰值翻倍，所以旋转图把像素上限降到 1600 万。
     */
    private const val MAX_PICKER_EDGE = 8192
    private const val MAX_PICKER_PIXELS = 24_000_000L
    private const val MAX_PICKER_PIXELS_ROTATED = 16_000_000L

    /**
     * 从 Uri 加载图片为 Bitmap，自动处理 EXIF 方向与内存采样。
     */
    fun loadBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            // 第一次：只读取尺寸（注意：decodeStream 此时按设计返回 null，不能用于判断失败）
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = context.contentResolver.openInputStream(uri)
            if (boundsStream == null) {
                DebugLog.log("loadBitmap: openInputStream(bounds) returned null")
                return null
            }
            boundsStream.use { input ->
                BitmapFactory.decodeStream(input, null, options)
            }
            DebugLog.log("loadBitmap: bounds=${options.outWidth}x${options.outHeight}")
            if (options.outWidth <= 0 || options.outHeight <= 0) return null

            val sampleSize = calculateInSampleSize(options.outWidth, options.outHeight, MAX_LOAD_EDGE)

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val decodeStream = context.contentResolver.openInputStream(uri)
            if (decodeStream == null) {
                DebugLog.log("loadBitmap: openInputStream(decode) returned null")
                return null
            }
            val decoded = decodeStream.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOptions)
            }
            if (decoded == null) {
                DebugLog.log("loadBitmap: decodeStream returned null")
                return null
            }
            DebugLog.log("loadBitmap: decoded=${decoded.width}x${decoded.height} sample=$sampleSize")

            val rotation = readExifRotation(context, uri)
            if (rotation != 0f) {
                val matrix = Matrix().apply { postRotate(rotation) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated != decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }
        } catch (t: Throwable) {
            DebugLog.log("loadBitmap: exception: $t")
            null
        }
    }

    /**
     * 取色器专用加载：显示位图尽量全分辨率，采样坐标一律是原图坐标。
     *
     * [修「取色时图片像素化」] 旧版取色器复用 [loadBitmap]：边长上限 2048、
     * inSampleSize 降采样（如 6000x4000 解成 1500x1000），采样读的是降采样
     * 位图的近似像素、坐标也是降采样坐标；绘制又关了过滤，放大/缩小都是
     * 最近邻，满屏马赛克。现在：
     *  - ≤2400 万像素（旋转图 ≤1600 万）：全分辨率解码，显示与采样同一张原图；
     *  - 超大图：显示位图降采样到上限内（绘制开平滑过滤，不再像素化），
     *    采样走 BitmapRegionDecoder 按原图坐标解码小块，读到的仍是原图像素；
     *    区域解码不可用（格式不支持等）时才退回显示位图的比例映射近似采样；
     *  - 解码 OOM 时自动加大降采样倍数重试（采样仍走区域解码保持精确）。
     */
    @Suppress("DEPRECATION") // BitmapRegionDecoder.newInstance(InputStream, Boolean)：minSdk 24 兼容写法
    fun loadPickerImage(context: Context, uri: Uri): PickerImageSource? {
        return try {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = context.contentResolver.openInputStream(uri)
            if (boundsStream == null) {
                DebugLog.log("loadPickerImage: openInputStream(bounds) returned null")
                return null
            }
            boundsStream.use { input ->
                BitmapFactory.decodeStream(input, null, boundsOptions)
            }
            val storedW = boundsOptions.outWidth
            val storedH = boundsOptions.outHeight
            DebugLog.log("loadPickerImage: bounds=${storedW}x$storedH")
            if (storedW <= 0 || storedH <= 0) return null

            val rotation = readExifRotation(context, uri).toInt()
            val maxPixels = if (rotation != 0) MAX_PICKER_PIXELS_ROTATED else MAX_PICKER_PIXELS
            var sampleSize = PickerMapping.pickerSampleSize(
                storedW, storedH, MAX_PICKER_EDGE, maxPixels,
            )

            var display: Bitmap? = null
            while (display == null && sampleSize <= 32) {
                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        BitmapFactory.decodeStream(input, null, decodeOptions)
                    }
                } catch (oom: OutOfMemoryError) {
                    DebugLog.log("loadPickerImage: OOM at sample=$sampleSize, retry larger")
                    null
                }
                if (decoded == null) {
                    // 解码失败也可能是内存不足被吞掉：加大倍数重试，实在不行才放弃
                    sampleSize *= 2
                    continue
                }
                display = if (rotation != 0) {
                    try {
                        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                        val rotated = Bitmap.createBitmap(
                            decoded, 0, 0, decoded.width, decoded.height, matrix, true,
                        )
                        if (rotated != decoded) decoded.recycle()
                        rotated
                    } catch (oom: OutOfMemoryError) {
                        DebugLog.log("loadPickerImage: OOM rotating at sample=$sampleSize")
                        decoded.recycle()
                        sampleSize *= 2
                        null
                    }
                } else {
                    decoded
                }
            }
            val displayBitmap = display ?: return null
            // [再修「取色器图片像素化」] 显示位图开启 mipmap：大图适配屏幕
            // 要缩小数倍绘制，只有双线性（isFilterBitmap）没有 mipmap 时
            // 是逐像素抽样，边缘锯齿、细节闪烁，看起来就像像素化；
            // 相册类应用靠 mipmap 做高质量缩小。开启后硬件加速绘制会
            // 生成 mipmap 链，缩小/放大都平滑。
            displayBitmap.setHasMipMap(true)
            val (originalW, originalH) = PickerMapping.orientedSize(storedW, storedH, rotation)
            val fullResolution = sampleSize == 1 &&
                displayBitmap.width == originalW && displayBitmap.height == originalH
            DebugLog.log(
                "loadPickerImage: display=${displayBitmap.width}x${displayBitmap.height} " +
                    "original=${originalW}x$originalH sample=$sampleSize full=$fullResolution",
            )

            // 超大图：开区域解码器按原图坐标精确采样；失败则退回比例映射近似采样
            var regionDecoder: BitmapRegionDecoder? = null
            var regionStream: InputStream? = null
            if (!fullResolution) {
                var stream: InputStream? = null
                try {
                    stream = context.contentResolver.openInputStream(uri)
                    if (stream != null) {
                        val decoder = BitmapRegionDecoder.newInstance(stream, false)
                        if (decoder != null &&
                            decoder.width == storedW && decoder.height == storedH
                        ) {
                            regionDecoder = decoder
                            regionStream = stream
                        } else {
                            decoder?.recycle()
                            stream.close()
                        }
                    }
                } catch (t: Throwable) {
                    DebugLog.log("loadPickerImage: region decoder unavailable: $t")
                    regionDecoder = null
                    regionStream = null
                    try {
                        stream?.close()
                    } catch (ignored: Throwable) {
                        // 关闭失败不影响降级采样
                    }
                }
            }

            PickerImageSource(
                displayBitmap = displayBitmap,
                originalWidth = originalW,
                originalHeight = originalH,
                isFullResolution = fullResolution,
                regionDecoder = regionDecoder,
                regionStream = regionStream,
                rotationDegrees = rotation,
                storedWidth = storedW,
                storedHeight = storedH,
            )
        } catch (t: Throwable) {
            DebugLog.log("loadPickerImage: exception: $t")
            null
        }
    }

    private fun readExifRotation(context: Context, uri: Uri): Float {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input: InputStream ->
                val exif = ExifInterface(input)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (t: Throwable) {
            0f
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sampleSize = 1
        while (max(width, height) / sampleSize > maxEdge) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /** 读取 Bitmap 的像素到数组（行优先）。 */
    fun extractPixels(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    /** 从像素数组创建 Bitmap。 */
    fun toBitmap(pixels: IntArray, width: Int, height: Int): Bitmap {
        require(pixels.size >= width * height)
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}

/**
 * 取色器的一张图：显示位图 + 原图尺寸 + 精确采样。
 *
 * [displayBitmap] 全分辨率时与原图同尺寸；超大图时是降采样版（只负责显示，
 * 绘制开平滑过滤）。[sampleColor] 的坐标一律是原图（EXIF 旋转后）坐标：
 * 全分辨率直接读显示位图；超大图用 BitmapRegionDecoder 解码采样点周边
 * 一小块原图并缓存（拖动取色时块内命中免重复解码）；区域解码不可用时
 * 才退回显示位图的比例映射近似值。用完必须 [close]。
 */
class PickerImageSource internal constructor(
    val displayBitmap: Bitmap,
    val originalWidth: Int,
    val originalHeight: Int,
    val isFullResolution: Boolean,
    private val regionDecoder: BitmapRegionDecoder?,
    private val regionStream: InputStream?,
    private val rotationDegrees: Int,
    private val storedWidth: Int,
    private val storedHeight: Int,
) {
    private var closed = false

    // 区域解码缓存块（显示方向坐标，[patchLeft, patchLeft+width) 区间）
    private var patchBitmap: Bitmap? = null
    private var patchLeft = 0
    private var patchTop = 0

    /** 读原图坐标 (x, y) 的像素颜色（ARGB）；越界或已关闭返回 null。 */
    @Synchronized
    fun sampleColor(x: Int, y: Int): Int? {
        if (closed) return null
        if (x !in 0 until originalWidth || y !in 0 until originalHeight) return null
        if (isFullResolution) {
            return try {
                displayBitmap.getPixel(x, y)
            } catch (t: Throwable) {
                null
            }
        }
        regionDecoder?.let { decoder ->
            sampleFromRegion(decoder, x, y)?.let { return it }
        }
        // 兜底：区域解码不可用时按比例映射到显示位图（近似值）
        val (dx, dy) = PickerMapping.displayPixelForOriginalPixel(
            x, y, originalWidth, originalHeight,
            displayBitmap.width, displayBitmap.height,
        )
        return try {
            displayBitmap.getPixel(dx, dy)
        } catch (t: Throwable) {
            null
        }
    }

    /** 用区域解码读原图像素；失败返回 null，由调用方走兜底。调用方已持锁。 */
    private fun sampleFromRegion(decoder: BitmapRegionDecoder, x: Int, y: Int): Int? {
        val cached = patchBitmap
        if (cached != null && !cached.isRecycled &&
            x in patchLeft until patchLeft + cached.width &&
            y in patchTop until patchTop + cached.height
        ) {
            return try {
                cached.getPixel(x - patchLeft, y - patchTop)
            } catch (t: Throwable) {
                null
            }
        }
        val patchSize = 256
        val left = (x - patchSize / 2)
            .coerceIn(0, max(0, originalWidth - patchSize))
        val top = (y - patchSize / 2)
            .coerceIn(0, max(0, originalHeight - patchSize))
        val right = min(originalWidth, left + patchSize)
        val bottom = min(originalHeight, top + patchSize)
        val oriented = decodeOrientedRegionLocked(decoder, left, top, right, bottom, 1)
            ?: return null
        if (oriented.width != right - left || oriented.height != bottom - top) {
            // 解码器返回尺寸与请求不一致时不信任它，避免采错像素
            oriented.recycle()
            return null
        }
        patchBitmap?.recycle()
        patchBitmap = oriented
        patchLeft = left
        patchTop = top
        return try {
            oriented.getPixel(x - left, y - top)
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * 解码原图（显示方向）矩形区域为位图，供放大时显示原图细节。
     *
     * [再修「取色器图片像素化」] 超大图（>2400 万像素，如 5000 万像素
     * 相机照片）显示位图是降采样的，放大后细节不足、看起来像素化；
     * 采样虽走区域解码是精确的，画面却还是降采样版。放大时把当前
     * 可见区域按原图分辨率解码出来叠在主图上，看到的就是原图细节。
     * [sampleSize] >1 时区域内再降采样（可见区域过大时封顶内存），
     * 仍远比整图降采样版清晰。返回位图归调用方所有，用完 recycle；
     * 全分辨率图或区域解码不可用时返回 null（主图本身已是原图）。
     */
    @Synchronized
    fun decodeDetailRegion(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        sampleSize: Int,
    ): Bitmap? {
        if (closed || isFullResolution) return null
        val decoder = regionDecoder ?: return null
        val l = left.coerceIn(0, originalWidth - 1)
        val t = top.coerceIn(0, originalHeight - 1)
        val r = right.coerceIn(l + 1, originalWidth)
        val b = bottom.coerceIn(t + 1, originalHeight)
        val bmp = decodeOrientedRegionLocked(
            decoder, l, t, r, b, sampleSize.coerceAtLeast(1),
        ) ?: return null
        bmp.setHasMipMap(true)
        return bmp
    }

    /** 区域解码（显示方向矩形 -> 显示方向位图）。调用方已持锁。 */
    private fun decodeOrientedRegionLocked(
        decoder: BitmapRegionDecoder,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        sampleSize: Int,
    ): Bitmap? {
        return try {
            // 显示方向的块换算成存储方向的矩形（旋转时宽高互换，取两角包围盒）
            val (ax, ay) = PickerMapping.orientedToStoredPixel(
                left, top, storedWidth, storedHeight, rotationDegrees,
            )
            val (bx, by) = PickerMapping.orientedToStoredPixel(
                right - 1, bottom - 1, storedWidth, storedHeight, rotationDegrees,
            )
            val rect = Rect(
                min(ax, bx), min(ay, by),
                max(ax, bx) + 1, max(ay, by) + 1,
            )
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sampleSize
            }
            val decoded = decoder.decodeRegion(rect, options) ?: return null
            if (rotationDegrees != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                val rotated = Bitmap.createBitmap(
                    decoded, 0, 0, decoded.width, decoded.height, matrix, true,
                )
                if (rotated != decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }
        } catch (t: Throwable) {
            DebugLog.log("PickerImageSource: region decode failed: $t")
            null
        }
    }

    /** 释放显示位图、缓存块与区域解码器；重复调用安全。 */
    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        patchBitmap?.recycle()
        patchBitmap = null
        try {
            regionDecoder?.recycle()
        } catch (ignored: Throwable) {
            // 回收失败不影响其余释放
        }
        try {
            regionStream?.close()
        } catch (ignored: Throwable) {
            // 关闭失败无碍
        }
        if (!displayBitmap.isRecycled) displayBitmap.recycle()
    }
}