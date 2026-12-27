package java.time

import java.time.format.DateTimeFormatter
import platform.Foundation.NSDate
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.NSISO8601DateFormatWithFractionalSeconds
import platform.Foundation.NSISO8601DateFormatWithInternetDateTime
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneForSecondsFromGMT
import platform.Foundation.timeZoneWithName

open class DateTimeException(message: String?) : RuntimeException(message)

interface TemporalAccessor {
    fun epochMillis(zone: ZoneId): Long
}

open class ZoneId internal constructor(internal val ns: NSTimeZone) {
    val id: String get() = ns.name
    override fun toString(): String = id
    override fun equals(other: Any?): Boolean = other is ZoneId && other.id == id
    override fun hashCode(): Int = id.hashCode()
    fun offsetSeconds(millis: Long): Int = ns.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(millis / 1000.0)).toInt()

    companion object {
        fun systemDefault(): ZoneId = ZoneId(NSTimeZone.localTimeZone)
        fun of(id: String): ZoneId = ZoneId(NSTimeZone.timeZoneWithName(id) ?: throw DateTimeException("Unknown zone $id"))
    }
}

class ZoneOffset private constructor(val totalSeconds: Int) : ZoneId(NSTimeZone.timeZoneForSecondsFromGMT(totalSeconds.toLong())) {
    override fun toString(): String = if (totalSeconds == 0) "Z" else {
        val a = kotlin.math.abs(totalSeconds)
        (if (totalSeconds < 0) "-" else "+") + (a / 3600).toString().padStart(2, '0') + ":" + (a / 60 % 60).toString().padStart(2, '0')
    }

    companion object {
        val UTC = ZoneOffset(0)
        fun ofTotalSeconds(seconds: Int): ZoneOffset = ZoneOffset(seconds)
    }
}

class Instant private constructor(private val millis: Long) : Comparable<Instant>, TemporalAccessor {
    fun toEpochMilli(): Long = millis
    val epochSecond: Long get() = Math.floorDiv(millis, 1000L)
    fun atZone(zone: ZoneId): ZonedDateTime = ZonedDateTime(this, zone)
    fun plusMillis(ms: Long): Instant = Instant(millis + ms)
    fun plusSeconds(s: Long): Instant = Instant(millis + s * 1000)
    fun isBefore(other: Instant): Boolean = millis < other.millis
    fun isAfter(other: Instant): Boolean = millis > other.millis
    override fun epochMillis(zone: ZoneId): Long = millis
    override fun compareTo(other: Instant): Int = millis.compareTo(other.millis)
    override fun equals(other: Any?): Boolean = other is Instant && other.millis == millis
    override fun hashCode(): Int = millis.hashCode()
    override fun toString(): String = iso(true).stringFromDate(NSDate.dateWithTimeIntervalSince1970(millis / 1000.0))

    companion object {
        val EPOCH = Instant(0)
        fun now(): Instant = Instant(System.currentTimeMillis())
        fun ofEpochMilli(millis: Long): Instant = Instant(millis)
        fun ofEpochSecond(seconds: Long): Instant = Instant(seconds * 1000)
        private fun iso(fraction: Boolean) = NSISO8601DateFormatter().apply {
            formatOptions = if (fraction) NSISO8601DateFormatWithInternetDateTime or NSISO8601DateFormatWithFractionalSeconds else NSISO8601DateFormatWithInternetDateTime
        }
        fun parse(text: CharSequence): Instant {
            val date = iso(true).dateFromString(text.toString()) ?: iso(false).dateFromString(text.toString()) ?: throw DateTimeException("Text '$text' could not be parsed")
            return Instant((date.timeIntervalSince1970 * 1000.0).toLong())
        }
    }
}

class LocalDate private constructor(val year: Int, val monthValue: Int, val dayOfMonth: Int) : Comparable<LocalDate>, TemporalAccessor {
    fun toEpochDay(): Long {
        val y = year.toLong() - if (monthValue <= 2) 1 else 0
        val era = Math.floorDiv(y, 400L)
        val yoe = y - era * 400
        val mp = (monthValue + 9) % 12
        val doy = (153 * mp + 2) / 5 + dayOfMonth - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    fun plusDays(days: Long): LocalDate = ofEpochDay(toEpochDay() + days)
    fun minusDays(days: Long): LocalDate = plusDays(-days)
    fun isBefore(other: LocalDate): Boolean = this < other
    fun isAfter(other: LocalDate): Boolean = this > other
    fun atStartOfDay(): LocalDateTime = LocalDateTime(this, 0, 0, 0, 0)
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)
    override fun epochMillis(zone: ZoneId): Long = atStartOfDay().epochMillis(zone)
    override fun compareTo(other: LocalDate): Int = toEpochDay().compareTo(other.toEpochDay())
    override fun equals(other: Any?): Boolean = other is LocalDate && other.toEpochDay() == toEpochDay()
    override fun hashCode(): Int = toEpochDay().hashCode()
    override fun toString(): String = "${year.toString().padStart(4, '0')}-${monthValue.toString().padStart(2, '0')}-${dayOfMonth.toString().padStart(2, '0')}"

    companion object {
        private fun isLeap(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
        private fun daysInMonth(year: Int, month: Int): Int = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (isLeap(year)) 29 else 28
            else -> throw DateTimeException("Invalid value for MonthOfYear: $month")
        }

        fun of(year: Int, month: Int, day: Int): LocalDate {
            val maxDay = daysInMonth(year, month)
            if (day !in 1..maxDay) throw DateTimeException("Invalid date '$year-$month-$day'")
            return LocalDate(year, month, day)
        }
        fun ofEpochDay(epochDay: Long): LocalDate {
            val z = epochDay + 719468
            val era = Math.floorDiv(z, 146097L)
            val doe = z - era * 146097
            val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
            val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
            val y = (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
            return LocalDate(y, m, d)
        }

        fun now(): LocalDate = Instant.now().atZone(ZoneId.systemDefault()).toLocalDate()
        fun parse(text: CharSequence): LocalDate {
            val m = Regex("""(-?\d{4,})-(\d{2})-(\d{2})""").matchEntire(text) ?: throw DateTimeException("Text '$text' could not be parsed")
            return of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
    }
}

class LocalDateTime internal constructor(private val date: LocalDate, val hour: Int, val minute: Int, val second: Int, val nano: Int) : Comparable<LocalDateTime>, TemporalAccessor {
    fun toLocalDate(): LocalDate = date
    fun toInstant(offset: ZoneOffset): Instant = Instant.ofEpochMilli(localMillis() - offset.totalSeconds * 1000L)
    private fun localMillis(): Long = date.toEpochDay() * 86_400_000L + hour * 3_600_000L + minute * 60_000L + second * 1000L + nano / 1_000_000
    override fun epochMillis(zone: ZoneId): Long {
        val guess = localMillis()
        return guess - zone.offsetSeconds(guess - zone.offsetSeconds(guess) * 1000L) * 1000L
    }
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)
    override fun compareTo(other: LocalDateTime): Int = localMillis().compareTo(other.localMillis())
    override fun equals(other: Any?): Boolean = other is LocalDateTime && other.localMillis() == localMillis()
    override fun hashCode(): Int = localMillis().hashCode()
    override fun toString(): String = "$date" + "T" + listOf(hour, minute, second).joinToString(":") { it.toString().padStart(2, '0') }

    companion object {
        fun now(): LocalDateTime = Instant.now().atZone(ZoneId.systemDefault()).toLocalDateTime()
        fun ofLocalMillis(local: Long): LocalDateTime {
            val day = Math.floorDiv(local, 86_400_000L)
            val inDay = local - day * 86_400_000L
            return LocalDateTime(LocalDate.ofEpochDay(day), (inDay / 3_600_000).toInt(), (inDay / 60_000 % 60).toInt(), (inDay / 1000 % 60).toInt(), (inDay % 1000 * 1_000_000).toInt())
        }
    }
}

class ZonedDateTime internal constructor(private val instant: Instant, val zone: ZoneId) : TemporalAccessor {
    private val local: LocalDateTime get() = LocalDateTime.ofLocalMillis(instant.toEpochMilli() + zone.offsetSeconds(instant.toEpochMilli()) * 1000L)
    fun toLocalDate(): LocalDate = local.toLocalDate()
    fun toLocalDateTime(): LocalDateTime = local
    fun toInstant(): Instant = instant
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)
    override fun epochMillis(zone: ZoneId): Long = instant.toEpochMilli()
    override fun toString(): String = "$local[${zone.id}]"
}

class OffsetDateTime private constructor(private val instant: Instant, internal val offset: ZoneOffset) : TemporalAccessor {
    override fun epochMillis(zone: ZoneId): Long = instant.toEpochMilli()
    override fun toString(): String = LocalDateTime.ofLocalMillis(instant.toEpochMilli() + offset.totalSeconds * 1000L).toString() + offset

    companion object {
        fun ofInstant(instant: Instant, zone: ZoneId): OffsetDateTime = OffsetDateTime(instant, ZoneOffset.ofTotalSeconds(zone.offsetSeconds(instant.toEpochMilli())))
    }
}

@kotlin.native.ObjCName("JavaDuration") class Duration private constructor(private val millis: Long) {
    fun toMillis(): Long = millis
    val seconds: Long get() = millis / 1000

    companion object {
        fun ofMillis(ms: Long): Duration = Duration(ms)
        fun ofSeconds(s: Long): Duration = Duration(s * 1000)
        fun between(a: Instant, b: Instant): Duration = Duration(b.toEpochMilli() - a.toEpochMilli())
    }
}
