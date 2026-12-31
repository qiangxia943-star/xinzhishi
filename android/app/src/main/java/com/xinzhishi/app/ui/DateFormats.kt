package com.xinzhishi.app.ui

import com.xinzhishi.app.data.TimelineBuilder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 格式器可跨线程共享，默认时区与时间线分组一致。 */
object DateFormats {
    private val defaultZone = TimelineBuilder.DEFAULT_ZONE.toZoneId()
    private val date = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
    private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
    private val monthDayTime = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
    private val backupStamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)

    fun formatDate(ms: Long, zone: ZoneId = defaultZone): String =
        date.format(Instant.ofEpochMilli(ms).atZone(zone))

    fun formatDateTime(ms: Long, zone: ZoneId = defaultZone): String =
        dateTime.format(Instant.ofEpochMilli(ms).atZone(zone))

    fun formatMonthDayTime(ms: Long, zone: ZoneId = defaultZone): String =
        monthDayTime.format(Instant.ofEpochMilli(ms).atZone(zone))

    fun formatBackupStamp(ms: Long, zone: ZoneId = defaultZone): String =
        backupStamp.format(Instant.ofEpochMilli(ms).atZone(zone))
}
