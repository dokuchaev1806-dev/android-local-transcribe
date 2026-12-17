package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.audio.WavReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavReaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun readsSamplesOf16BitMonoWav() {
        val file = wav(shortArrayOf(0, 16384, -16384, 32767))
        val samples = WavReader.readAll(file)
        assertEquals(4, samples.size)
        assertEquals(0f, samples[0], 0.0001f)
        assertEquals(0.5f, samples[1], 0.0001f)
        assertEquals(-0.5f, samples[2], 0.0001f)
        assertEquals(1f, samples[3], 0.0001f)
    }

    @Test
    fun maxSecondsTrimsTheTail() {
        val sixteenK = ShortArray(16000 * 2)
        val file = wav(sixteenK)
        val oneSecond = WavReader.read(file, maxSeconds = 1)
        assertEquals(16000, oneSecond.size)
    }

    @Test
    fun missingOrForeignFileGivesNothing() {
        assertTrue(WavReader.readAll(File(tmp.root, "нет.wav")).isEmpty())
        val text = File(tmp.root, "не-wav.txt").apply { writeText("просто текст") }
        assertTrue(WavReader.readAll(text).isEmpty())
    }

    private fun wav(samples: ShortArray): File {
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) data.putShort(s)
        val bytes = data.array()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + bytes.size)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(16000)
        header.putInt(32000)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(bytes.size)
        val file = File(tmp.root, "test-${samples.size}.wav")
        file.writeBytes(header.array() + bytes)
        return file
    }
}
