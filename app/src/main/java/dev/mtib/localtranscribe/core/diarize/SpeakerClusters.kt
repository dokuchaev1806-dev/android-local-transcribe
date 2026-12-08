package dev.mtib.localtranscribe.core.diarize

import kotlin.math.sqrt

/**
 * Groups phrases of one recording by voice. Similar fingerprints join an existing speaker, a
 * different one starts the next "Голос N". Kept deliberately simple: conversations have a handful
 * of voices, and an over-eager split is worse than a merge.
 */
class SpeakerClusters(
    private val threshold: Float = 0.55f,
    private val maxSpeakers: Int = 6,
) {
    private val sums = mutableListOf<FloatArray>()
    private val counts = mutableListOf<Int>()

    val size: Int get() = sums.size

    fun assign(embedding: FloatArray): String? {
        if (embedding.isEmpty()) return null
        val vector = normalize(embedding) ?: return null
        var best = -1
        var bestSimilarity = -1f
        for (index in sums.indices) {
            val centroid = normalize(sums[index]) ?: continue
            var dot = 0f
            for (i in vector.indices) dot += vector[i] * centroid[i]
            if (dot > bestSimilarity) {
                bestSimilarity = dot
                best = index
            }
        }
        if (best >= 0 && (bestSimilarity >= threshold || sums.size >= maxSpeakers)) {
            add(best, embedding)
            return label(best)
        }
        sums.add(embedding.copyOf())
        counts.add(1)
        return label(sums.size - 1)
    }

    private fun add(index: Int, embedding: FloatArray) {
        val sum = sums[index]
        for (i in sum.indices) sum[i] += embedding[i]
        counts[index] = counts[index] + 1
    }

    private fun label(index: Int): String = "Голос ${index + 1}"

    private fun normalize(vector: FloatArray): FloatArray? {
        var norm = 0f
        for (value in vector) norm += value * value
        norm = sqrt(norm)
        if (norm <= 0f) return null
        return FloatArray(vector.size) { vector[it] / norm }
    }
}
