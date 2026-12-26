package com.aim.folder_file_saver.utils

import java.io.File
import java.net.URL
import java.nio.file.Files
import java.util.GregorianCalendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileUtilsTest {

    private val mimeToExtension: (String) -> String? = {
        mapOf(
            "image/png" to "png", "image/jpeg" to "jpg", "video/mp4" to "mp4",
            "application/pdf" to "pdf", "application/octet-stream" to "bin",
        )[it]
    }

    @Test
    fun categoryIsPickedFromExtensionIgnoringCase() {
        assertEquals(FileCategory.PICTURES, FileCategory.fromExtension("JPG"))
        assertEquals(FileCategory.PICTURES, FileCategory.fromExtension("png"))
        assertEquals(FileCategory.VIDEOS, FileCategory.fromExtension("mp4"))
        assertEquals(FileCategory.MUSIC, FileCategory.fromExtension("mp3"))
        assertEquals(FileCategory.MUSIC, FileCategory.fromExtension("m4a"))
        assertEquals(FileCategory.DOCUMENTS, FileCategory.fromExtension("pdf"))
        assertEquals(FileCategory.DOCUMENTS, FileCategory.fromExtension(""))
        assertEquals(FileCategory.PICTURES, FileCategory.fromExtension("gif"))
        assertEquals(FileCategory.VIDEOS, FileCategory.fromExtension("MOV"))
        assertEquals(FileCategory.MUSIC, FileCategory.fromExtension("wav"))
    }

    @Test
    fun fileNameComesFromUrlPathWithoutQuery() {
        assertEquals(
            "fff.png",
            FileUtils.resolveDownloadFileName(
                "https://dummyimage.com/300/09f/fff.png?text=hi#top", null, "image/png",
                mimeToExtension, "fallback",
            ),
        )
    }

    @Test
    fun extensionIsAddedFromContentTypeWhenUrlHasNone() {
        assertEquals(
            "photo-1576039716094-066beef36943.jpg",
            FileUtils.resolveDownloadFileName(
                "https://images.unsplash.com/photo-1576039716094-066beef36943?ixlib=rb-1.2.1&q=80",
                null, "image/jpeg; charset=binary", mimeToExtension, "fallback",
            ),
        )
    }

    @Test
    fun contentDispositionWins() {
        assertEquals(
            "report 2024.pdf",
            FileUtils.resolveDownloadFileName(
                "https://example.com/download?id=1",
                "attachment; filename=\"report 2024.pdf\"", "application/pdf",
                mimeToExtension, "fallback",
            ),
        )
        assertEquals(
            "naïve file.txt",
            FileUtils.fileNameFromContentDisposition(
                "attachment; filename=\"fallback.txt\"; filename*=UTF-8''na%C3%AFve%20file.txt",
            ),
        )
    }

    @Test
    fun preferredNameWinsAndGetsAnExtension() {
        assertEquals(
            "my photo.png",
            FileUtils.resolveDownloadFileName(
                "https://example.com/a.jpg", "attachment; filename=\"b.jpg\"", "image/png",
                mimeToExtension, "fallback", preferredName = "my photo",
            ),
        )
    }

    @Test
    fun numberAfterADotIsNotAnExtension() {
        fun nameFor(preferredName: String, contentType: String) = FileUtils.resolveDownloadFileName(
            "https://example.com/42", null, contentType, mimeToExtension, "fallback", preferredName,
        )
        assertEquals("report v1.2.pdf", nameFor("report v1.2", "application/pdf"))
        assertEquals("Invoice No. 12.pdf", nameFor("Invoice No. 12", "application/pdf"))
        assertEquals("backup.7z", nameFor("backup.7z", "application/pdf"))
        assertEquals("backup.7z.001", nameFor("backup.7z.001", "application/octet-stream"))
        assertEquals("backup.bin", nameFor("backup", "application/octet-stream"))
    }

    @Test
    fun extensionComesFromTheServerOrUrlWhenTheContentTypeIsGeneric() {
        fun nameFor(url: String, contentDisposition: String?, contentType: String?, preferredName: String?) =
            FileUtils.resolveDownloadFileName(
                url, contentDisposition, contentType, mimeToExtension, "fallback", preferredName,
            )
        val generic = "application/octet-stream"
        assertEquals("invoice.pdf", nameFor("https://a.com/x.pdf?id=1", null, generic, "invoice"))
        assertEquals("invoice.pdf", nameFor("https://a.com/x.pdf", null, null, "invoice"))
        assertEquals("invoice.pdf", nameFor("https://a.com/x.pdf", null, "binary/octet-stream", "invoice"))
        assertEquals("invoice.pdf", nameFor("https://a.com/42", "attachment; filename=\"b.pdf\"", generic, "invoice"))
        assertEquals("report v1.2.pdf", nameFor("https://a.com/x.pdf", null, generic, "report v1.2"))
        assertEquals("invoice.png", nameFor("https://a.com/x.pdf", null, "image/png", "invoice"))
        assertEquals("invoice.bin", nameFor("https://a.com/42", null, generic, "invoice"))
        assertEquals("invoice", nameFor("https://a.com/42", null, null, "invoice"))
        assertEquals("x.7z.001", nameFor("https://a.com/x.7z.001", null, generic, null))
    }

    @Test
    fun timestampedNameKeepsTheExtension() {
        val time = GregorianCalendar(2026, 11, 31, 23, 59, 58).time
        assertEquals("photo 20261231_235958000.jpg", FileUtils.timestampedName("photo.jpg", time))
        assertEquals("notes 20261231_235958000", FileUtils.timestampedName("notes", time))
    }

    @Test
    fun credentialsStayOnTheSameHostAfterRedirect() {
        val harmless = mapOf("Accept" to "image/*", "user-agent" to "x")
        val all = harmless + mapOf("Authorization" to "Bearer x", "X-Api-Key" to "x", "Cookie" to "x")
        fun after(from: String, to: String) = FileUtils.headersAfterRedirect(all, URL(from), URL(to))

        assertEquals(all, after("https://a.com/1", "https://A.com:443/2"))
        assertEquals(all, after("http://a.com/1", "https://a.com/1"))
        assertEquals(harmless, after("https://a.com/1", "https://b.com/1"))
        assertEquals(harmless, after("https://a.com/1", "https://cdn.a.com/1"))
        assertEquals(harmless, after("https://a.com/1", "http://a.com/1"))
        assertEquals(harmless, after("https://a.com/1", "https://a.com:8443/1"))
    }

    @Test
    fun sampleSizeNeverGoesBelowTheTarget() {
        assertEquals(1, FileUtils.sampleSize(400, 200, 300, 150))
        assertEquals(1, FileUtils.sampleSize(400, 200, 800, 400))
        assertEquals(2, FileUtils.sampleSize(400, 200, 200, 100))
        assertEquals(32, FileUtils.sampleSize(12000, 9000, 300, 225))
        assertEquals(1, FileUtils.sampleSize(4000, 100, 10, 100))
    }

    @Test
    fun fallbackNameIsUsedForBareHost() {
        assertEquals(
            "fallback.png",
            FileUtils.resolveDownloadFileName(
                "https://example.com/", null, "image/png", mimeToExtension, "fallback",
            ),
        )
    }

    @Test
    fun sanitizeRemovesPathSeparators() {
        assertEquals("a_b_c.png", FileUtils.sanitizeFileName("a/b\\c.png"))
        assertEquals("My App", FileUtils.sanitizeFileName(" My App "))
    }

    @Test
    fun uniqueFileAddsCounter() {
        val dir = Files.createTempDirectory("ffs").toFile()
        try {
            assertEquals("a.png", FileUtils.uniqueFile(dir, "a.png").name)
            File(dir, "a.png").writeText("x")
            assertEquals("a (1).png", FileUtils.uniqueFile(dir, "a.png").name)
            File(dir, "a (1).png").writeText("x")
            assertEquals("a (2).png", FileUtils.uniqueFile(dir, "a.png").name)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun targetSizeKeepsAspectRatioWhenOneSideIsZero() {
        assertNull(FileUtils.targetSize(400, 200, 0, 0))
        assertEquals(100 to 100, FileUtils.targetSize(400, 200, 100, 100))
        assertEquals(100 to 50, FileUtils.targetSize(400, 200, 100, 0))
        assertEquals(200 to 100, FileUtils.targetSize(400, 200, 0, 100))
    }
}
