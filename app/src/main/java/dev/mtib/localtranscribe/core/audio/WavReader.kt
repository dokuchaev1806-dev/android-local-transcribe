package dev.mtib.localtranscribe.core.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads the 16-bit mono WAV we write back into float samples in [-1, 1]. */
object WavReader {
    fun readAll(file: File): FloatArray = read(file, maxSeconds = 0)

    fun read(file: File, maxSeconds: Int): FloatArray {
        if (!file.exists()) return FloatArray(0)
        return runCatching {
            val bytes = file.readBytes()
            if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF") return FloatArray(0)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var offset = 12
            while (offset + 8 <= bytes.size) {
                val id = String(bytes, offset, 4)
                val size = buffer.getInt(offset + 4)
                if (id == "data") {
                    val start = offset + 8
                    val available = minOf(size, bytes.size - start)
                    val limit = if (maxSeconds > 0) {
                        minOf(available, maxSeconds * SAMPLE_RATE * 2)
                    } else {
                        available
                    }
                    val count = limit / 2
                    val out = FloatArray(count)
                    for (i in 0 until count) {
                        out[i] = buffer.getShort(start + i * 2) / 32768f
                    }
                    return out
                }
                if (size <= 0) break
                offset += 8 + size
            }
            FloatArray(0)
        }.getOrDefault(FloatArray(0))
    }

    private const val SAMPLE_RATE = 16000
}
