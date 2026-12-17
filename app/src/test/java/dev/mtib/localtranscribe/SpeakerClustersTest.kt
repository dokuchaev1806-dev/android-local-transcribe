package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.diarize.SpeakerClusters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeakerClustersTest {
    @Test
    fun sameVoiceStaysOneSpeaker() {
        val clusters = SpeakerClusters()
        val voice = floatArrayOf(1f, 0.2f, 0.1f, 0.4f)
        assertEquals("Голос 1", clusters.assign(voice))
        assertEquals("Голос 1", clusters.assign(voice.map { it * 0.9f }.toFloatArray()))
        assertEquals("Голос 1", clusters.assign(voice.copyOf()))
        assertEquals(1, clusters.size)
    }

    @Test
    fun differentVoicesGetDifferentLabels() {
        val clusters = SpeakerClusters()
        assertEquals("Голос 1", clusters.assign(floatArrayOf(1f, 0f, 0f, 0f)))
        assertEquals("Голос 2", clusters.assign(floatArrayOf(0f, 1f, 0f, 0f)))
        assertEquals(2, clusters.size)
    }

    @Test
    fun noiseIsNotASpeaker() {
        val clusters = SpeakerClusters()
        assertNull(clusters.assign(FloatArray(0)))
        assertNull(clusters.assign(floatArrayOf(0f, 0f, 0f)))
        assertEquals(0, clusters.size)
    }

    @Test
    fun atMostSixVoices() {
        val clusters = SpeakerClusters(threshold = 0.99f, maxSpeakers = 6)
        for (i in 1..10) {
            val vector = FloatArray(10) { if (it == i - 1) 1f else 0f }
            clusters.assign(vector)
        }
        assertEquals(6, clusters.size)
    }

    @Test
    fun longRecordingStillRecognisesTheFirstVoice() {
        val clusters = SpeakerClusters()
        val first = floatArrayOf(0.9f, 0.1f, 0.3f)
        clusters.assign(first)
        repeats(5) { clusters.assign(floatArrayOf(0.8f, 0.2f, 0.25f)) }
        clusters.assign(floatArrayOf(0.1f, 0.95f, 0.1f))
        assertEquals("Голос 1", clusters.assign(first.copyOf()))
    }

    private fun repeats(times: Int, block: () -> Unit) {
        repeat(times) { block() }
    }
}
