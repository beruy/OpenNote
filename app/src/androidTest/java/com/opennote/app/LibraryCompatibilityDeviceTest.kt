package com.opennote.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Temporary fixtures verify the libraries replaced during the warning cleanup. */
class LibraryCompatibilityDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun updatedHandwritingLibraryLoadsAndCreatesItsRecognizer() {
        System.loadLibrary("digitalink")
        val identifier = requireNotNull(DigitalInkRecognitionModelIdentifier.fromLanguageTag("tr"))
        val model = DigitalInkRecognitionModel.builder(identifier).build()
        DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build()).close()
    }

    @Test fun importedJpegRespectsExifRotation() {
        val file = File.createTempFile("exif-rotation-", ".jpg", context.cacheDir)
        val bitmap = createBitmap(120, 80)
        try {
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val imported = NoteFiles.image(context, Uri.fromFile(file))
            val decoded = requireNotNull(imageBitmap(imported.image))
            assertEquals(80, decoded.width)
            assertEquals(120, decoded.height)
        } finally {
            bitmap.recycle()
            file.delete()
        }
    }

    @Test fun pdfOutlineSurvivesPasswordEncryptionWithUpdatedCryptoLibrary() {
        PDFBoxResourceLoader.init(context)
        val file = File.createTempFile("encrypted-outline-", ".pdf", context.cacheDir)
        try {
            PDDocument().use { pdf ->
                val page = PDPage()
                pdf.addPage(page)
                pdf.documentCatalog.documentOutline = PDDocumentOutline().apply {
                    addLast(PDOutlineItem().apply {
                        title = "Encrypted chapter"
                        setDestination(page)
                    })
                }
                pdf.protect(StandardProtectionPolicy("owner", "", AccessPermission()).apply {
                    encryptionKeyLength = 256
                    isPreferAES = true
                })
                pdf.save(file)
            }
            val navigation = readPdfNavigation(context, Uri.fromFile(file), null, setOf(0),
                includeBookmarks = true, readLinks = true) { null }
            assertEquals("Encrypted chapter", navigation.bookmarks.getValue(0).single().title)
        } finally {
            file.delete()
        }
    }
}
