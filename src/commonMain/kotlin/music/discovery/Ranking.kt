package music.discovery

import kotlinx.serialization.Serializable

@Serializable
data class RankedTrack(
    val recording: Recording,
    val score: Double,
    val evidence: List<Observation>,
)

sealed interface RankingResult {
    data class Ranked(
        val tracks: List<RankedTrack>,
        val incomplete: List<Metric>,
        val used: List<Metric>,
    ) : RankingResult

    data class Unresolved(
        val incomplete: List<Metric>,
    ) : RankingResult
}

internal val idOrder = compareBy<RecordingId>(RecordingId::namespace, RecordingId::value)

fun rank(
    tracklist: List<Recording>,
    observations: List<Observation>,
    metrics: List<WeightedMetric>,
    strategy: Strategy,
    top: Int,
): RankingResult {
    require(top in 1..MAX_TOP_TRACKS && metrics.isNotEmpty())
    require(metrics.map(WeightedMetric::metric).distinct().size == metrics.size)
    val ids = tracklist.map(Recording::id).toSet()
    require(ids.size == tracklist.size)
    val cohorts = observations.filter { it.recording in ids }.groupBy(Observation::metric)
    val rows =
        metrics.map { weighted ->
            val grouped = cohorts[weighted.metric].orEmpty().groupBy(Observation::recording)
            weighted to grouped.filterValues { it.size == 1 }.mapValues { it.value.single() }
        }
    val (complete, incomplete) = rows.partition { (_, data) -> ids.isNotEmpty() && data.keys == ids }
    if (complete.isEmpty()) return RankingResult.Unresolved(incomplete.map { it.first.metric })
    val used = if (strategy == Strategy.PRIORITY) complete.take(1) else complete
    val scores = used.map { (weight, values) -> weight to normalize(values.values.toList()) }
    val maxWeight = used.maxOf { it.first.weight }
    val scale = used.sumOf { it.first.weight / maxWeight }
    val all =
        tracklist
            .map { track ->
                val score = scores.sumOf { (w, row) -> (w.weight / maxWeight) * row.getValue(track.id) } / scale
                RankedTrack(track, score, used.map { (_, values) -> values.getValue(track.id) })
            }.sortedWith(
                compareByDescending<RankedTrack>(RankedTrack::score).thenComparator { a, b ->
                    idOrder.compare(a.recording.id, b.recording.id)
                },
            )
    val selected =
        when (strategy) {
            Strategy.PRIORITY, Strategy.CONSENSUS -> {
                all.take(top)
            }

            Strategy.UNION -> {
                val members =
                    scores
                        .flatMap { (_, row) ->
                            val order = compareByDescending<RecordingId> { row.getValue(it) }.then(idOrder)
                            row.keys.sortedWith(order).take(top)
                        }.toSet()
                all.filter { it.recording.id in members }
            }
        }
    return RankingResult.Ranked(selected, incomplete.map { it.first.metric }, used.map { it.first.metric })
}

private fun normalize(values: List<Observation>): Map<RecordingId, Double> {
    if (values.size == 1) return mapOf(values.single().recording to 1.0)
    var offset = 0
    return values
        .sortedByDescending(Observation::value)
        .groupBy(Observation::value)
        .values
        .flatMap { ties ->
            val averageRank = offset + (ties.size - 1) / 2.0
            offset += ties.size
            ties.map { it.recording to 1.0 - averageRank / (values.size - 1) }
        }.toMap()
}
