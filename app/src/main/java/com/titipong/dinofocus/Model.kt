package com.titipong.dinofocus

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

const val MODE_WORK = "work"
const val MODE_SHORT = "short"
const val CANCEL_MS = 10_000L
const val MAX_FOCUS_MS = 90 * 60_000L
const val NO_TAG = "ไม่ระบุ"
const val BACKUP_FILE = "DinoFocus-backup.json"
const val SYNC_FILE = "DinoFocus-sync.json"
const val SYNC_DIR = "DinoFocus-backup"
const val OLD_SYNC_DIR = "DinoFocus"
const val NO_TAG_COLOR = 0xFF94A3B8

val TAG_COLORS = listOf(
    0xFF3B82F6, 0xFFF97316, 0xFF10B981, 0xFFEC4899,
    0xFFEAB308, 0xFF8B5CF6, 0xFF06B6D4, 0xFFEF4444,
)

@Serializable
data class Tag(val name: String, val color: Long, val updatedAt: Long = 0)

/** One finished focus round. dead = the user gave up and the dino became a grave. */
@Serializable
data class Entry(
    val id: String = "",
    val sp: String,
    val ts: Long,
    val workSec: Int = 0,
    val targetMin: Int = 0,
    val tag: String? = null,
    val dead: Boolean = false,
) {
    val species get() = Dinos.get(sp)
    val spriteId get() = if (dead) "grave" else sp
    val day get() = dayKey(ts)
}

@Serializable
data class Session(val accumulated: Long = 0, val runStart: Long? = null, val notified: Boolean = false)

@Serializable
data class AppData(
    val mode: String = MODE_WORK,
    val collection: List<Entry> = emptyList(),
    val totalPomos: Int = 0,
    val dailyPomos: Map<String, Int> = emptyMap(),
    val dailyWorkSec: Map<String, Int> = emptyMap(),
    val streak: Int = 0,
    val lastDay: String? = null,
    val session: Session = Session(),
    val pet: String = "rex",
    val tags: List<Tag> = listOf(
        Tag("อ่านหนังสือ", TAG_COLORS[0]),
        Tag("Blender", TAG_COLORS[1]),
        Tag("Solidwork", TAG_COLORS[2]),
    ),
    val tag: String? = null,
    val workMin: Int = 25,
    val shortMin: Int = 5,
    /** Deleted tags (lower-case name → when), so a delete also reaches the other phones when syncing. */
    val deletedTags: Map<String, Long> = emptyMap(),
) {
    fun minutesFor(mode: String) = if (mode == MODE_WORK) workMin else shortMin
    fun tagColor(name: String?): Long =
        if (name == null || name == NO_TAG) NO_TAG_COLOR else tags.firstOrNull { it.name == name }?.color ?: NO_TAG_COLOR
    fun entriesOn(day: String) = collection.indices.filter { collection[it].day == day }
    fun minutesOn(day: String) = (dailyWorkSec[day] ?: 0) / 60
    /** Daily minutes, rounds, total and streak rebuilt from the rounds themselves (used after a sync merge). */
    fun recomputed(): AppData {
        val ws = HashMap<String, Int>()
        val rounds = HashMap<String, Int>()
        val aliveDays = HashSet<String>()
        collection.forEach { e ->
            ws[e.day] = (ws[e.day] ?: 0) + e.workSec
            rounds[e.day] = (rounds[e.day] ?: 0) + 1
            if (!e.dead) aliveDays.add(e.day)
        }
        val last = aliveDays.maxOrNull()
        var streak = 0
        if (last != null) {
            var d = LocalDate.parse(last)
            while (aliveDays.contains(d.toString())) { streak++; d = d.minusDays(1) }
        }
        return copy(dailyWorkSec = ws, dailyPomos = rounds, totalPomos = collection.size, lastDay = last, streak = streak)
    }
    fun roundsOn(day: String) = (dailyPomos[day] ?: 0).takeIf { it > 0 }
        ?: collection.count { it.day == day }
}

object SliderCfg {
    fun range(mode: String) = if (mode == MODE_WORK) 15..60 else 5..25
}

// ── dates (viewer's own timezone, Thai labels like the web app) ─────────
private val zone: ZoneId get() = ZoneId.systemDefault()
private val TH_DAYS = arrayOf("จันทร์", "อังคาร", "พุธ", "พฤหัส", "ศุกร์", "เสาร์", "อาทิตย์")
private val TH_MONTHS = arrayOf("ม.ค.", "ก.พ.", "มี.ค.", "เม.ย.", "พ.ค.", "มิ.ย.", "ก.ค.", "ส.ค.", "ก.ย.", "ต.ค.", "พ.ย.", "ธ.ค.")
private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

fun dayKey(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
fun todayKey(): String = LocalDate.now(zone).toString()
fun keyToDate(k: String): LocalDate = LocalDate.parse(k)
fun thWeekday(d: LocalDate) = TH_DAYS[d.dayOfWeek.value - 1]
fun thDayMonth(d: LocalDate) = "${d.dayOfMonth} ${TH_MONTHS[d.monthValue - 1]}"
fun thHeaderDate(d: LocalDate) = "${thWeekday(d)} ${thDayMonth(d)}"
fun thMonth(d: LocalDate) = TH_MONTHS[d.monthValue - 1]
fun thDateYear(d: LocalDate) = "${thDayMonth(d)} ${String.format("%02d", (d.year + 543) % 100)}"
fun thLongDate(d: LocalDate) = "${thWeekday(d)} ${thDayMonth(d)} ${String.format("%02d", (d.year + 543) % 100)}"
fun hhmm(ms: Long): String = HHMM.format(Instant.ofEpochMilli(ms).atZone(zone))
fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

fun fmtClock(totalSecIn: Long): String {
    val totalSec = maxOf(0L, totalSecIn)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

/** Backup file: the whole AppData plus a small header. Plain AppData JSON is accepted on import too. */
@Serializable
data class Backup(
    val app: String = "DinoFocus",
    val version: Int = 1,
    val exportedAt: Long = 0,
    /** Phone that wrote the file (shown in the sync tab). */
    val device: String = "",
    val data: AppData,
) {
    companion object {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

        fun parse(text: String): AppData? = parseBackup(text)?.data

        /** Backup with its header; a plain AppData file comes back with an empty header. */
        fun parseBackup(text: String): Backup? {
            parseExactBackup(text)?.let { return it }
            // some cloud folders do not truncate on overwrite, leaving old bytes after the JSON:
            // retry with the text cut after each closing brace, last one first
            var end = text.lastIndexOf('}')
            var tries = 0
            while (end > 0 && tries < 50) {
                parseExactBackup(text.substring(0, end + 1))?.let { return it }
                end = text.lastIndexOf('}', end - 1)
                tries++
            }
            return null
        }

        private fun parseExactBackup(text: String): Backup? {
            runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
                ?.takeIf { it.app == "DinoFocus" }?.let { return it }
            return runCatching { json.decodeFromString(AppData.serializer(), text) }.getOrNull()
                ?.takeIf { text.contains("\"collection\"") }?.let { Backup(data = it) }
        }
    }
}

/** Every round needs an id so syncing never counts it twice; older rounds get a stable one from their content. */
/** Drop the seconds of every round (ids are assigned first, so older ids stay the same on every phone). */
fun AppData.withWholeMinutes(): AppData =
    copy(collection = collection.map { if (it.workSec % 60 != 0) it.copy(workSec = it.workSec / 60 * 60) else it })

fun AppData.withEntryIds(): AppData =
    copy(collection = collection.map { if (it.id.isBlank()) it.copy(id = "${it.ts}-${it.sp}-${it.workSec}") else it })

/**
 * Splits a finished focus round across local calendar days whenever it crosses midnight.
 * Example: 23:30 → 00:30 becomes two entries (30 min on the first day, 30 min on the second day).
 * Whole minutes are distributed across days so their sum matches the round's total whole minutes,
 * and zero-minute boundary slivers are dropped (unless the whole round is under 1 minute).
 */
fun buildRoundEntries(
    startMs: Long,
    endMs: Long,
    sp: String,
    targetMin: Int,
    tag: String?,
    dead: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
    idGen: () -> String = { java.util.UUID.randomUUID().toString() },
): List<Entry> {
    val safeStart = minOf(startMs, endMs)
    val totalMs = endMs - safeStart
    val totalMin = Math.round(totalMs / 1000.0).toInt() / 60

    if (totalMs <= 0L) {
        return listOf(Entry(id = idGen(), sp = sp, ts = endMs, workSec = 0, targetMin = targetMin, tag = tag, dead = dead))
    }

    data class Seg(val ts: Long, val ms: Long)
    val segs = ArrayList<Seg>(2)
    var cursor = safeStart
    while (cursor < endMs) {
        val day = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
        val nextMidnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val segEnd = minOf(endMs, nextMidnight)
        // If this segment ends on midnight, stamp it 1 ms before midnight so Entry.day belongs to this day.
        val ts = if (segEnd == nextMidnight) nextMidnight - 1 else segEnd
        segs.add(Seg(ts = ts, ms = segEnd - cursor))
        cursor = segEnd
    }

    // Distribute whole minutes across segments (largest-remainder method) so the parts add up to totalMin.
    val mins = IntArray(segs.size) { (segs[it].ms / 60_000L).toInt() }
    val deficit = totalMin - mins.sum()
    if (deficit > 0) {
        val order = segs.indices.sortedByDescending { segs[it].ms % 60_000L }
        for (k in 0 until minOf(deficit, order.size)) mins[order[k]]++
    }

    val kept = segs.indices.filter { mins[it] > 0 }
    if (kept.isEmpty()) {
        // Under 1 minute total (e.g. an early give-up): keep a single entry on the day with the most time.
        val best = segs.indices.maxByOrNull { segs[it].ms } ?: (segs.size - 1)
        return listOf(Entry(id = idGen(), sp = sp, ts = segs[best].ts, workSec = 0, targetMin = targetMin, tag = tag, dead = dead))
    }
    return kept.map { i ->
        Entry(
            id = idGen(),
            sp = sp,
            ts = segs[i].ts,
            workSec = mins[i] * 60,
            targetMin = targetMin,
            tag = tag,
            dead = dead,
        )
    }
}

/**
 * Sync merge: union of rounds by id (this device's copy wins on a tie), tags merged by name,
 * daily totals rebuilt from the rounds. This device keeps its own settings and running round.
 */
fun mergeData(local: AppData, remote: AppData?): AppData {
    val l = local.withEntryIds().withWholeMinutes()
    if (remote == null) return l.recomputed()
    val r = remote.withEntryIds().withWholeMinutes()
    val all = LinkedHashMap<String, Entry>()
    (l.collection + r.collection).forEach { all.putIfAbsent(it.id, it) }
    val (tags, deleted) = mergeTags(l, r)
    val selected = l.tag?.takeIf { s -> tags.any { it.name == s } }
    return l.copy(collection = all.values.sortedBy { it.ts }, tags = tags, deletedTags = deleted, tag = selected).recomputed()
}

/**
 * Tags by name (case-insensitive): the newest event wins. A tag stays if it was added or re-added after
 * its latest delete on any phone; otherwise it is removed everywhere. Rounds keep their tag name.
 */
fun mergeTags(l: AppData, r: AppData): Pair<List<Tag>, Map<String, Long>> {
    val deleted = HashMap<String, Long>()
    (l.deletedTags.entries + r.deletedTags.entries).forEach { (k, t) -> deleted[k] = maxOf(deleted[k] ?: 0L, t) }
    val byName = LinkedHashMap<String, Tag>()
    (l.tags + r.tags).forEach { t ->
        val k = t.name.lowercase()
        val have = byName[k]
        byName[k] = if (have == null) t else have.copy(updatedAt = maxOf(have.updatedAt, t.updatedAt))
    }
    val kept = byName.filter { (k, t) -> t.updatedAt > (deleted[k] ?: -1L) }
    return kept.values.toList() to deleted.filterKeys { it !in kept.keys }
}
