package com.aim.folder_file_saver

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import com.aim.folder_file_saver.utils.ErrorCode
import com.aim.folder_file_saver.utils.FileUtils
import com.aim.folder_file_saver.utils.SaverException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Writes resized copies of images. The original file is never changed.
 *
 * Images are turned the right way up, as the EXIF orientation of camera photos
 * is not copied, and shrunk while decoding, so large photos do not fill the memory.
 */
object ImageResizer {

    /**
     * Resizes [source] to [width] x [height] and writes it into [outputDir].
     * When one side is 0, it is calculated from the aspect ratio.
     * JPEG stays JPEG; every other format is written as PNG.
     */
    fun resize(source: File, width: Int, height: Int, outputDir: File): File {
        if (!source.isFile) {
            throw SaverException(ErrorCode.FILE_NOT_FOUND, "File not found: ${source.path}")
        }
        val resized = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeWithImageDecoder(source, width, height)
        } else {
            decodeWithBitmapFactory(source, width, height)
        }

        val isJpeg = source.extension.lowercase() in setOf("jpg", "jpeg")
        val format = if (isJpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
        val fileName = if (isJpeg) source.name else "${source.nameWithoutExtension}.png"
        val output = File(outputDir, fileName)

        try {
            FileOutputStream(output).use { stream ->
                if (!resized.compress(format, 100, stream)) {
                    throw SaverException(ErrorCode.SAVE_FAILED, "Could not encode the resized image")
                }
            }
        } finally {
            resized.recycle()
        }
        return output
    }

    /** ImageDecoder applies the orientation and scales while decoding. */
    @RequiresApi(Build.VERSION_CODES.P)
    internal fun decodeWithImageDecoder(source: File, width: Int, height: Int): Bitmap =
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                FileUtils.targetSize(info.size.width, info.size.height, width, height)
                    ?.let { (targetWidth, targetHeight) -> decoder.setTargetSize(targetWidth, targetHeight) }
                // Hardware bitmaps cannot be read back reliably on every device.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Keep what could be read of a truncated image, like BitmapFactory does.
                decoder.setOnPartialImageListener { true }
            }
        } catch (e: IOException) {
            throw SaverException(ErrorCode.INVALID_IMAGE, "Not a readable image: ${source.name}", e)
        }

    /** For Android 8.1 and lower, which have no ImageDecoder. */
    internal fun decodeWithBitmapFactory(source: File, width: Int, height: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)

        val orientation = orientationOf(source)
        val isSideways = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
        val uprightWidth = if (isSideways) bounds.outHeight else bounds.outWidth
        val uprightHeight = if (isSideways) bounds.outWidth else bounds.outHeight
        val (targetWidth, targetHeight) =
            FileUtils.targetSize(uprightWidth, uprightHeight, width, height)
                ?: throw SaverException(ErrorCode.INVALID_IMAGE, "Not a readable image: ${source.name}")

        val options = BitmapFactory.Options().apply {
            inSampleSize = FileUtils.sampleSize(uprightWidth, uprightHeight, targetWidth, targetHeight)
        }
        val decoded = BitmapFactory.decodeFile(source.path, options)
            ?: throw SaverException(ErrorCode.INVALID_IMAGE, "Not a readable image: ${source.name}")

        val upright = Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height, matrixFor(orientation), true,
        )
        if (upright !== decoded) decoded.recycle()
        val scaled = Bitmap.createScaledBitmap(upright, targetWidth, targetHeight, true)
        if (scaled !== upright) upright.recycle()
        return scaled
    }

    private fun orientationOf(source: File): Int = try {
        ExifInterface(source.path)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (e: IOException) {
        ExifInterface.ORIENTATION_NORMAL // Not a format with EXIF data.
    }

    /** The transformation that turns an image with this EXIF [orientation] the right way up. */
    private fun matrixFor(orientation: Int) = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
        }
    }
}
