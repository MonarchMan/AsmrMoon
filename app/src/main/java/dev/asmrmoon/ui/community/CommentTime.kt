package dev.asmrmoon.ui.community

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalQueries
import java.util.Locale

private val hourMinute = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val monthDay = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT)

/** 先转换到设备时区，再按本地自然日比较。缺失时区的时间按本地处理，纯日期不补造零点。 */
internal fun commentTime(raw: String?, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String? {
    val value = raw?.trim()?.takeUnless { it.isEmpty() || it.startsWith("0001-") } ?: return null
    return try {
        val time = if (value.length == 10) null else {
            val parsed = DateTimeFormatter.ISO_DATE_TIME.parse(value.replace(' ', 'T'))
            val local = LocalDateTime.from(parsed)
            val offset = parsed.query(TemporalQueries.offset())
            if (offset == null) local else local.atOffset(offset).atZoneSameInstant(zone).toLocalDateTime()
        }
        val date = time?.toLocalDate() ?: LocalDate.parse(value)
        when {
            date == today && time != null -> hourMinute.format(time)
            date in today.minusYears(1)..today -> monthDay.format(date)
            else -> date.toString()
        }
    } catch (_: DateTimeException) { null }
}
