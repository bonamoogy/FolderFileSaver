package com.aim.folder_file_saver.utils

import java.io.File
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The kind of folder a file is saved into, picked from its extension.
 *
 * [folderName] is the default suffix of the app folder ("<App name> Pictures"),
 * and [location] is the `SaveLocation` name reported to Dart.
 */
enum class FileCategory(val folderName: String, val location: String) {
    PICTURES("Pictures", "pictures"),
    VIDEOS("Videos", "videos"),
    MUSIC("Audios", "music"),
    DOCUMENTS("Documents", "documents");

    companion object {
        fun fromExtension(extension: String): FileCategory =
            when (extension.lowercase()) {
                "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp" -> PICTURES
                "mp4", "mov", "m4v", "3gp", "webm", "mkv" -> VIDEOS
                "mp3", "m4a", "wav", "aac", "ogg", "flac", "opus" -> MUSIC
                else -> DOCUMENTS
            }
    }
}

/** Pure helpers kept free of Android APIs so they can be unit tested on the JVM. */
object FileUtils {

    /** Request headers that are safe to send to another host. */
    private val harmlessHeaders = setOf("accept", "accept-encoding", "accept-language", "user-agent")

    private val invalidFileNameChars = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    /** Replaces characters that are not allowed in a file or folder name. */
    fun sanitizeFileName(name: String): String =
        name.replace(invalidFileNameChars, "_").trim().trim('.')

    /** Reads the file name from a `Content-Disposition` header, if it has one. */
    fun fileNameFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null

        // RFC 5987: filename*=UTF-8''encoded%20name.png
        Regex("""filename\*\s*=\s*([^']*)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
            .find(header)?.let { match ->
                val charset = match.groupValues[1].ifBlank { "UTF-8" }
                val decoded = runCatching {
                    URLDecoder.decode(match.groupValues[2].trim(), charset)
                }.getOrNull()
                if (!decoded.isNullOrBlank()) return decoded
            }

        return Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
            .find(header)
            ?.groupValues?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    /** Returns the last path segment of [url] without its query or fragment. */
    fun fileNameFromUrl(url: String): String? {
        val path = runCatching { URI(url).path }.getOrNull()
            ?: url.substringBefore('?').substringBefore('#')
        return path.trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() }
    }

    /**
     * Picks a safe file name for a download.
     *
     * The name comes from the `Content-Disposition` header, then the URL path. When
     * that name has no extension, [extensionForMimeType] supplies one from the
     * response's `Content-Type`, or else the server's name or the URL does. The "2"
     * of "report v1.2" is not an extension.
     */
    fun resolveDownloadFileName(
        url: String,
        contentDisposition: String?,
        contentType: String?,
        extensionForMimeType: (String) -> String?,
        fallbackBaseName: String,
        preferredName: String? = null,
    ): String {
        val suggestedNames = listOfNotNull(
            fileNameFromContentDisposition(contentDisposition),
            fileNameFromUrl(url),
        )
        val rawName = preferredName?.takeIf { it.isNotBlank() } ?: suggestedNames.firstOrNull()
        var name = rawName?.let(::sanitizeFileName)?.takeIf { it.isNotEmpty() }
            ?: fallbackBaseName

        val currentExtension = File(name).extension
        if (!looksLikeExtension(currentExtension)) {
            val mimeType = contentType?.substringBefore(';')?.trim()?.lowercase()
            // Many servers send this for any file, so it says nothing about the type.
            val isGeneric = mimeType == "application/octet-stream"
            val extension = mimeType?.takeUnless { isGeneric }?.let(extensionForMimeType)
                ?: suggestedNames.map { File(it).extension }.firstOrNull(::looksLikeExtension)
                // Turns "a" into "a.bin", but leaves "a.7z.001" alone.
                ?: mimeType?.takeIf { isGeneric && currentExtension.isEmpty() }?.let(extensionForMimeType)
            if (!extension.isNullOrEmpty()) name = "$name.$extension"
        }
        return name
    }

    /** Whether [extension] can be a file extension: short, alphanumeric, and not just a number. */
    private fun looksLikeExtension(extension: String): Boolean =
        extension.length in 1..10 &&
            extension.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } &&
            extension.any { !it.isDigit() }

    /**
     * The headers to send after a redirect [from] one URL [to] another. All of them
     * on the same host, otherwise only harmless ones, so that tokens and API keys
     * do not reach a server they were not meant for.
     */
    fun headersAfterRedirect(headers: Map<String, String>, from: URL, to: URL): Map<String, String> {
        val sameHost = from.host.equals(to.host, ignoreCase = true)
        val sameOrigin = sameHost && from.protocol == to.protocol && portOf(from) == portOf(to)
        val upgradedToHttps = sameHost &&
            from.protocol == "http" && portOf(from) == 80 &&
            to.protocol == "https" && portOf(to) == 443
        if (sameOrigin || upgradedToHttps) return headers
        return headers.filterKeys { it.lowercase() in harmlessHeaders }
    }

    private fun portOf(url: URL): Int = if (url.port == -1) url.defaultPort else url.port

    /** Returns a file in [dir] named [fileName], adding " (1)", " (2)"… if it already exists. */
    fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate

        val base = candidate.nameWithoutExtension
        val extension = candidate.extension.let { if (it.isEmpty()) "" else ".$it" }
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($index)$extension")
            index++
        }
        return candidate
    }

    /** Adds the date and time to [fileName]: "photo.jpg" gives "photo 20261231_235959123.jpg". */
    fun timestampedName(fileName: String, time: Date): String {
        val file = File(fileName)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmssSSS", Locale.US).format(time)
        val extension = if (file.extension.isEmpty()) "" else ".${file.extension}"
        return "${file.nameWithoutExtension} $timestamp$extension"
    }

    /**
     * How much to shrink an image while decoding it, as a power of 2, so that it takes
     * less memory but is still at least [targetWidth] x [targetHeight].
     */
    fun sampleSize(originalWidth: Int, originalHeight: Int, targetWidth: Int, targetHeight: Int): Int {
        var sampleSize = 1
        while (originalWidth / (sampleSize * 2) >= targetWidth &&
            originalHeight / (sampleSize * 2) >= targetHeight
        ) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /**
     * Works out the size to resize an image to. When only one of [width] or
     * [height] is given (the other is 0), the original aspect ratio is kept.
     * Returns null when no resize is needed.
     */
    fun targetSize(originalWidth: Int, originalHeight: Int, width: Int, height: Int): Pair<Int, Int>? {
        if (width <= 0 && height <= 0) return null
        if (originalWidth <= 0 || originalHeight <= 0) return null

        val targetWidth = if (width > 0) width else
            (originalWidth.toLong() * height / originalHeight).toInt().coerceAtLeast(1)
        val targetHeight = if (height > 0) height else
            (originalHeight.toLong() * width / originalWidth).toInt().coerceAtLeast(1)
        return targetWidth to targetHeight
    }
}
