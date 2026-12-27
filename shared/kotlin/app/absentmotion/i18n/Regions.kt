package app.absentmotion.i18n

private val BritishEnglish = ("001 150 AG AI AT AU BB BE BM BS BW BZ CC CH CK CM CX CY CZ DE DG DK DM ER ES FI FJ FK FM FR GB GD GG GH GI GM GS GY HK HU ID IE IL IM IN IO IT " +
    "JE JM KE KI KN KY LC LR LS MG MO MS MT MU MV MW MY NA NF NG NL NO NR NU NZ PG PK PL PN PT PW RO RW SB SC SD SE SG SH SI SK SL SS SX SZ TC TK TO TT TV TZ UG VC VG VU WS ZA ZM ZW").split(' ').toSet()
private val EuropeanPortuguese = "AO CH CV FR GQ GW LU MO MZ PT ST TL".split(' ').toSet()

internal fun writtenAs(language: String, region: String?): String? = when {
    language == "en" && region in BritishEnglish -> "GB"
    language == "pt" && region in EuropeanPortuguese -> "PT"
    else -> region
}
