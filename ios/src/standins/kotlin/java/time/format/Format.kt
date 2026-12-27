package java.time.format

import java.time.TemporalAccessor
import java.time.ZoneId
import java.util.Locale
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterLongStyle
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSDateFormatterFullStyle
import platform.Foundation.NSLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.timeZoneForSecondsFromGMT
import platform.Foundation.timeZoneWithName

@kotlin.native.ObjCName("JavaFormatStyle") enum class FormatStyle { FULL, LONG, MEDIUM, SHORT }

class DecimalStyle private constructor() {
    companion object {
        val STANDARD = DecimalStyle()
    }
}

class DateTimeParseException(message: String?) : java.time.DateTimeException(message)

class DateTimeFormatter private constructor(private val pattern: String?, private val style: FormatStyle?, val locale: Locale, private val ascii: Boolean = false) {
    fun withLocale(locale: Locale): DateTimeFormatter = DateTimeFormatter(pattern, style, locale, ascii)
    fun withDecimalStyle(style: DecimalStyle): DateTimeFormatter = DateTimeFormatter(pattern, this.style, locale, true)

    fun format(temporal: TemporalAccessor): String {
        val zone = ZoneId.systemDefault()
        val f = NSDateFormatter()
        f.locale = NSLocale(localeIdentifier = locale.toLanguageTag().replace('-', '_') + if (pattern != null) "@calendar=gregorian;numbers=latn" else if (ascii) "@numbers=latn" else "")
        f.timeZone = when (temporal) {
            is java.time.ZonedDateTime -> platform.Foundation.NSTimeZone.timeZoneWithName(temporal.zone.id)
            is java.time.OffsetDateTime -> platform.Foundation.NSTimeZone.timeZoneForSecondsFromGMT(temporal.offset.totalSeconds.toLong())
            else -> null
        } ?: platform.Foundation.NSTimeZone.localTimeZone
        if (pattern != null) f.dateFormat = pattern else {
            f.dateStyle = when (style) {
                FormatStyle.FULL -> NSDateFormatterFullStyle
                FormatStyle.LONG -> NSDateFormatterLongStyle
                FormatStyle.MEDIUM -> NSDateFormatterMediumStyle
                else -> NSDateFormatterShortStyle
            }
            f.timeStyle = NSDateFormatterNoStyle
        }
        return f.stringFromDate(NSDate.dateWithTimeIntervalSince1970(temporal.epochMillis(zone) / 1000.0))
    }

    companion object {
        fun ofPattern(pattern: String): DateTimeFormatter = DateTimeFormatter(pattern, null, Locale.getDefault())
        fun ofPattern(pattern: String, locale: Locale): DateTimeFormatter = DateTimeFormatter(pattern, null, locale)
        fun ofLocalizedDate(style: FormatStyle): DateTimeFormatter = DateTimeFormatter(null, style, Locale.getDefault())
        val ISO_LOCAL_DATE: DateTimeFormatter = DateTimeFormatter("yyyy-MM-dd", null, Locale.ROOT)
    }
}
