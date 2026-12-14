package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class AudioTranscriptionTest {
    @Test fun multipartContainsModelAndBinaryFileWithSafeHeaders() {
        val audio = transcriptionAudio("lecture\r\n\".wav",byteArrayOf(1,2,3,0,4))
        val output = ByteArrayOutputStream().also { writeTranscriptionRequest(it,audio,"fixture-boundary") }.toByteArray()
        val text = String(output,Charsets.ISO_8859_1)
        assertTrue(text.contains("name=\"model\"\r\n\r\ngpt-4o-transcribe\r\n"))
        assertTrue(text.contains("filename=\"lecture___.wav\""))
        assertTrue(text.contains("Content-Type: audio/wav\r\n\r\n"))
        assertTrue(text.endsWith("\r\n--fixture-boundary--\r\n"))
        assertTrue(output.toList().windowed(5).any { it == audio.bytes.toList() })
    }
    @Test fun chosenModelAndLanguageAreSent() {
        val audio = transcriptionAudio("talk.m4a",byteArrayOf(1,2,3))
        val text = ByteArrayOutputStream().also { writeTranscriptionRequest(it,audio,"b","gpt-4o-mini-transcribe","tr") }.toString("UTF-8")
        assertTrue(text.contains("name=\"model\"\r\n\r\ngpt-4o-mini-transcribe\r\n"))
        assertTrue(text.contains("name=\"language\"\r\n\r\ntr\r\n"))
        assertThrows(IllegalArgumentException::class.java) { writeTranscriptionRequest(ByteArrayOutputStream(),audio,"b","bad model") }
    }
    @Test fun onlySpeechToTextModelsAreOfferedWithTheDefaultFirst() {
        val response = """{"data":[{"id":"gpt-4o"},{"id":"whisper-1"},{"id":"gpt-4o-mini-transcribe"},{"id":"gpt-4o-transcribe"},
            {"id":"gpt-4o-transcribe-diarize"},{"id":"gpt-realtime"},{"id":"gpt-4o-mini-transcribe"}]}"""
        assertEquals(listOf("gpt-4o-transcribe","gpt-4o-mini-transcribe","whisper-1"),transcriptionModels(response))
    }
    @Test fun embeddedMpegFourRecordingGetsAFormatBearingFilename() {
        val audio = transcriptionAudio("Audio recording - select to play",byteArrayOf(0,0,0,20)+"ftypM4A ".toByteArray())
        assertEquals("recording.m4a",audio.name)
        assertEquals("audio/mp4",audio.mime)
    }
    @Test fun invalidFilesAndTranscriptFailuresAreNotSilentlyTruncated() {
        assertThrows(IllegalArgumentException::class.java) { transcriptionAudio("empty.mp3",byteArrayOf()) }
        assertThrows(IllegalStateException::class.java) { transcriptionAudio("wrong.txt",byteArrayOf(1)) }
        assertThrows(IllegalArgumentException::class.java) { checkedTranscript(" ") }
        assertThrows(IllegalArgumentException::class.java) { checkedTranscript("x".repeat(40001)) }
        assertEquals("spoken words",checkedTranscript(" spoken words "))
        assertEquals(40000,checkedTranscript("x".repeat(40000)).length)
    }
    @Test fun savedTranscriptFeedsStudySourcesAndRetainsOtherMaterial() {
        val audio = StudyMaterial("Lecture",StudyMaterialKind.AUDIO_TRANSCRIPT,checkedTranscript("Cells transmit signals."))
        val pdf = StudyMaterial("Slides",StudyMaterialKind.DOCUMENT,"Neurons have axons.")
        val text = studyMaterialsText(listOf(pdf,audio))
        assertTrue(text.contains("Neurons have axons.") && text.contains("Cells transmit signals."))
        assertFalse(studyMaterialsText(listOf(pdf,audio.copy(included = false))).contains(audio.text))
    }
}
