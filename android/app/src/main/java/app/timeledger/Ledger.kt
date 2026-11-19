package app.timeledger

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID

internal val ledgerJson = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
internal fun ledgerID(): String = UUID.randomUUID().toString()
internal fun categoryKey(value: String): String =
    Normalizer.normalize(value.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

@Serializable
data class LedgerPoint(val lat: Double, val lng: Double, val accuracy: Double? = null, val source: String = "map")

@Serializable
data class LedgerRecord(
    val id: String = ledgerID(),
    val day: String = LocalDate.now().toString(),
    val time: String = "",
    val zone: String = ZoneId.systemDefault().id,
    val occurredAt: Long? = null,
    val product: String = "",
    val brand: String = "",
    val place: String = "",
    val review: String = "",
    val categoryID: String? = null,
    val score: Int? = null,
    val point: LedgerPoint? = null,
    val createdAt: Long = 0,
    val createdBy: String = "",
    val editedAt: Long = 0,
    val editedBy: String = "",
) {
    val title: String get() = listOf(product, brand, place, review.take(28)).firstOrNull { it.isNotBlank() }
        ?: score?.let { "$it 分" } ?: if (point != null) "地图标记" else "记录"
    val detail: String get() = listOf(brand, place).filter { it.isNotBlank() && it != title }.joinToString(" · ")
    val hasContent: Boolean get() = listOf(product, brand, place, review).any { it.isNotBlank() } ||
        point != null || score != null
    val valid: Boolean get() = hasContent && runCatching { LocalDate.parse(day).toString() == day }.getOrDefault(false) &&
        (time.isEmpty() || (time.length == 5 && runCatching { LocalTime.parse(time); true }.getOrDefault(false))) &&
        (score == null || score in 1..5) && (point?.let {
            it.lat in -90.0..90.0 && it.lng in -180.0..180.0 && (it.accuracy?.let { accuracy -> accuracy.isFinite() && accuracy >= 0 } ?: true)
        } ?: true)

    fun prepare(device: String, now: Long = System.currentTimeMillis()): LedgerRecord = copy(
        product = product.trim(), brand = brand.trim(), place = place.trim(), review = review.trim(),
        createdAt = if (createdAt == 0L) now else createdAt,
        createdBy = createdBy.ifBlank { device }, editedAt = now, editedBy = device,
        occurredAt = if (time.isBlank()) null else LocalDateTime.parse("${day}T$time")
            .atZone(ZoneId.of(zone)).toInstant().toEpochMilli(),
    )
}

@Serializable
data class LedgerCategory(val name: String, val id: String = ledgerID()) {
    val key: String get() = categoryKey(name)
}

@Serializable
data class LedgerItem(val record: LedgerRecord? = null, val category: LedgerCategory? = null, val deleted: Boolean = false) {
    val id: String get() = record?.id ?: category?.id.orEmpty()
    val valid: Boolean get() = (record == null) != (category == null) &&
        runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false) &&
        (record?.valid ?: (category?.key?.isNotEmpty() == true))
}

@Serializable
data class LedgerVersion(val revision: Int, val item: LedgerItem)

@Serializable
data class LedgerMutation(val base: Int, val item: LedgerItem, val operation: String = ledgerID())

@Serializable
data class LedgerConflict(val local: LedgerItem, val remote: LedgerVersion)

@Serializable
data class LedgerSession(val endpoint: String, val book: String, val token: String, val key: String)

@Serializable
data class LedgerState(
    val device: String = ledgerID(),
    val confirmed: Map<String, LedgerVersion> = emptyMap(),
    val pending: List<LedgerMutation> = emptyList(),
    val conflicts: Map<String, LedgerConflict> = emptyMap(),
    val cursor: Long = 0,
    val session: LedgerSession? = null,
    val pairing: LedgerPairing? = null,
    val linked: Boolean = false,
) {
    val items: Map<String, LedgerVersion> get() = confirmed + pending.associate {
        it.item.id to LedgerVersion(it.base + 1, it.item)
    }
    val records: List<LedgerVersion> get() = items.values
        .filter { !it.item.deleted && it.item.record != null }
        .sortedWith(compareByDescending<LedgerVersion> { it.item.record?.day }
            .thenByDescending { it.item.record?.time }
            .thenByDescending { it.item.record?.createdAt }
            .thenBy { it.item.id })
    val categories: List<LedgerCategory> get() = items.values
        .filterNot { it.item.deleted }.mapNotNull { it.item.category }
        .sortedBy { it.id }.distinctBy { it.key }.sortedBy { it.name }
    fun category(id: String?): LedgerCategory? = items[id]?.item?.category

    fun brands(query: String = ""): List<String> {
        val search = categoryKey(query)
        return records.mapNotNull { it.item.record?.brand }.filter { it.isNotBlank() && categoryKey(it).contains(search) }
            .distinctBy(::categoryKey)
    }

    fun brand(product: String): String? {
        val search = categoryKey(product)
        if (search.isEmpty()) return null
        return records.mapNotNull { it.item.record }.filter { categoryKey(it.product) == search && it.brand.isNotBlank() }
            .distinctBy { categoryKey(it.brand) }.singleOrNull()?.brand
    }

    fun enqueue(item: LedgerItem): LedgerState =
        copy(pending = pending + LedgerMutation(items[item.id]?.revision ?: 0, item))

    fun accept(version: LedgerVersion, operation: String? = null): LedgerState {
        val id = version.item.id
        return copy(
            confirmed = if (version.revision > (confirmed[id]?.revision ?: 0)) confirmed + (id to version) else confirmed,
            pending = if (operation == null) pending else pending.filterNot { it.operation == operation },
        )
    }

    fun reject(id: String, version: LedgerVersion): LedgerState {
        val latest = pending.lastOrNull { it.item.id == id } ?: return this
        return copy(pending = pending.filterNot { it.item.id == id }, conflicts = conflicts + (id to LedgerConflict(latest.item, version)))
            .accept(version)
    }
}

internal fun dayTitle(day: LocalDate): String = "${day.monthValue}月${day.dayOfMonth}日"
internal fun weekDay(day: LocalDate): String = listOf("一", "二", "三", "四", "五", "六", "日")[day.dayOfWeek.value - 1]

internal fun preceding(day: LocalDate, month: Boolean, available: List<LocalDate>): LocalDate {
    val end = (if (month) day.withDayOfMonth(1) else day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))).minusDays(1)
    val start = if (month) end.withDayOfMonth(1) else end.minusDays(6)
    return available.filter { it >= start && it <= end }.maxOrNull() ?: end
}
