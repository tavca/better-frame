package io.github.tavca.betterframe.slideshow

import io.github.tavca.betterframe.data.ShuffleMode
import io.github.tavca.betterframe.data.SortOrder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/** What the shuffler needs to know about an item. */
data class PlayItem(
    val id: Long,
    val name: String,
    /** Date taken, or when it was added (epoch millis). */
    val date: Long,
    val showCount: Int = 0,
    /** Album weight inside a meta album (1 = normal). */
    val weight: Float = 1f,
)

data class ShuffleConfig(
    val mode: ShuffleMode = ShuffleMode.RANDOM,
    val sortOrder: SortOrder = SortOrder.DATE_ASC,
    val halfLifeDays: Int = 90,
    val strength: Int = 4,
    val avoidRepeats: Int = 20,
)

/**
 * Picks the next item to show. Keeps a history, so "previous" goes back through what was
 * actually shown and "next" after going back replays it before picking new items.
 */
class Shuffler(
    private val random: Random = Random.Default,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    var config: ShuffleConfig = ShuffleConfig()
        set(value) {
            if (field != value) { field = value; sorted = null; bag.clear() }
        }

    private var items: Map<Long, PlayItem> = emptyMap()
    private var sorted: List<PlayItem>? = null
    private val bag = ArrayDeque<Long>()
    private val history = ArrayList<Long>()
    private var cursor = -1
    private val localShows = HashMap<Long, Int>()

    val size: Int get() = items.size
    val current: PlayItem? get() = history.getOrNull(cursor)?.let(items::get)

    fun setItems(list: List<PlayItem>) {
        val currentId = history.getOrNull(cursor)
        items = list.associateBy { it.id }
        sorted = null
        // Drop history entries that no longer exist, keeping the cursor on the same item.
        val kept = history.filter { it in items }
        history.clear(); history.addAll(kept)
        cursor = currentId?.let { history.lastIndexOf(it) }?.takeIf { it >= 0 } ?: (history.size - 1)
        bag.retainAll { it in items }
    }

    fun next(): PlayItem? {
        if (items.isEmpty()) return null
        if (cursor < history.size - 1) {
            cursor++
            return items[history[cursor]]
        }
        val pick = pickNew() ?: return null
        history += pick.id
        if (history.size > MAX_HISTORY) history.subList(0, history.size - MAX_HISTORY).clear()
        cursor = history.size - 1
        localShows[pick.id] = (localShows[pick.id] ?: 0) + 1
        return pick
    }

    /** Shows [id] now (a photo chosen in the album view); the slideshow continues from there. */
    fun jumpTo(id: Long): PlayItem? {
        val item = items[id] ?: return null
        if (cursor < history.size - 1) history.subList(cursor + 1, history.size).clear()
        history += id
        if (history.size > MAX_HISTORY) history.subList(0, history.size - MAX_HISTORY).clear()
        cursor = history.size - 1
        localShows[id] = (localShows[id] ?: 0) + 1
        bag.remove(id)
        return item
    }

    fun previous(): PlayItem? {
        if (cursor <= 0) return current
        cursor--
        return items[history[cursor]]
    }

    private fun pickNew(): PlayItem? = when (config.mode) {
        ShuffleMode.SEQUENTIAL -> pickSequential()
        ShuffleMode.RANDOM -> if (items.values.all { it.weight == 1f }) pickFromBag() else pickWeighted()
        else -> pickWeighted()
    }

    private fun pickSequential(): PlayItem {
        val list = sorted ?: items.values.sortedWith(comparator(config.sortOrder)).also { sorted = it }
        val last = history.lastOrNull()?.let(items::get)
        val idx = if (last == null) -1 else list.indexOfFirst { it.id == last.id }
        return list[(idx + 1) % list.size]
    }

    /** Every item once per round, in random order, without repeating across the round boundary. */
    private fun pickFromBag(): PlayItem {
        while (true) {
            if (bag.isEmpty()) {
                val ids = items.keys.shuffled(random).toMutableList()
                val last = history.lastOrNull()
                if (ids.size > 1 && ids.first() == last) { ids[0] = ids[1].also { ids[1] = ids[0] } }
                bag.addAll(ids)
            }
            val id = bag.removeFirst()
            items[id]?.let { return it }
        }
    }

    private fun pickWeighted(): PlayItem {
        val all = items.values.toList()
        if (all.size == 1) return all[0]
        val avoid = min(config.avoidRepeats, all.size / 2)
        val recent = if (avoid > 0) history.takeLast(avoid).toHashSet() else emptySet()
        val candidates = all.filter { it.id !in recent }.ifEmpty { all }
        val weights = DoubleArray(candidates.size) { i -> weightOf(candidates[i]) }
        val total = weights.sum()
        var r = random.nextDouble() * total
        for (i in candidates.indices) {
            r -= weights[i]
            if (r <= 0) return candidates[i]
        }
        return candidates.last()
    }

    internal fun weightOf(item: PlayItem): Double {
        val base = item.weight.toDouble().coerceAtLeast(0.01)
        val c = config
        val mode = when (c.mode) {
            ShuffleMode.PREFER_NEW -> {
                val ageDays = ((now() - item.date).coerceAtLeast(0)) / DAY_MS.toDouble()
                1.0 + c.strength * 2.0.pow(-ageDays / c.halfLifeDays.coerceAtLeast(1))
            }
            ShuffleMode.PREFER_UNSEEN -> 1.0 / (1 + item.showCount + (localShows[item.id] ?: 0))
            ShuffleMode.ON_THIS_DAY -> if (isOnThisDay(item.date)) 1.0 + c.strength * 5 else 1.0
            else -> 1.0
        }
        return base * mode
    }

    private fun isOnThisDay(date: Long): Boolean {
        val today = Instant.ofEpochMilli(now()).atZone(zone).toLocalDate()
        val d = Instant.ofEpochMilli(date).atZone(zone).toLocalDate()
        if (d.year >= today.year) return false
        val sameYear = runCatching { d.withYear(today.year) }.getOrElse { LocalDate.of(today.year, 2, 28) }
        return abs(ChronoUnit.DAYS.between(today, sameYear)) <= 3
    }

    companion object {
        private const val MAX_HISTORY = 500
        private const val DAY_MS = 24L * 60 * 60 * 1000

        fun comparator(order: SortOrder): Comparator<PlayItem> = when (order) {
            SortOrder.DATE_ASC -> compareBy<PlayItem> { it.date }.thenBy { it.name }
            SortOrder.DATE_DESC -> compareByDescending<PlayItem> { it.date }.thenBy { it.name }
            SortOrder.NAME_ASC -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            SortOrder.NAME_DESC -> compareBy<PlayItem, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.reversed()
        }
    }
}
