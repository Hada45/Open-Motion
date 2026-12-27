package app.absentmotion.effects

private val Fillers = setOf("a", "an", "the", "to", "of", "in", "on", "it", "is", "and", "or", "my", "me", "i", "that", "with", "for", "make", "makes", "making", "like", "look", "looks", "effect", "effects",
    "add", "adds", "want", "video", "picture", "layer", "image", "clip", "thing", "something", "some", "as", "when", "so", "at", "up", "into", "from", "be", "can", "will", "give", "gives", "turn", "turns", "get", "very", "more", "style", "use")

private val Meanings: Map<String, String> = listOf(
    "earthquake wobble tremble vibrate shaky camerashake" to "shake jitter oscillate",
    "old vintage retro nostalgic tape cassette 80s 90s television tv crt" to "vhs scanlines grain sepia static",
    "movie film cinema cinematic" to "grain vignette tune temperature",
    "anime comic manga cartoonish drawn sketch pencil" to "cartoon halftone edges posterize",
    "blurry unfocused bokeh dof depth" to "blur lens gaussian",
    "speed fast motionblur whoosh" to "motion blur streaks directional",
    "shiny shine bloom bright light lights lighting" to "glow light flare sweep exposure",
    "neon" to "glow edge electric",
    "fire smoke fog mist cloud" to "turbulence clouds particles",
    "snow rain sparkle sparkles confetti dust" to "particles starfield",
    "space galaxy stars" to "starfield star",
    "water liquid wave waves sea ocean" to "ripple wave liquid",
    "greenscreen green background remove cutout transparent" to "key chroma luma matte spill",
    "black white grayscale greyscale gray grey monochrome" to "saturation duotone threshold",
    "color colour colors colours grading grade tone lut" to "hue saturation balance tune temperature",
    "warm cold cool orange teal" to "temperature balance tone",
    "8bit pixelated pixels censor retrogame" to "pixelate mosaic dither pixel",
    "hacker computer broken corrupted error" to "glitch corruption datamosh split",
    "chromatic aberration rgb" to "split chromatic",
    "zoom zooming" to "zoom scale pulse",
    "spinning rotate rotating rotation twist" to "spin rotate swirl swing",
    "bounce bouncing jump pop" to "popcorn pulse oscillate swing",
    "copy copies duplicate clone many multiple" to "repeat tile echo grid",
    "trail ghost afterimage follow" to "echo feedback slice",
    "music beat bass song sound rhythm" to "beat audio",
    "flash flashing strobe blinking" to "flash flicker blink",
    "border stroke edge edges line" to "outline edges contour",
    "shade shadow" to "shadow",
    "3d three-dimensional depth" to "3d cube extrude cylinder prism",
    "ball globe planet sphere round" to "spherize ellipsoid reorient",
    "mirror reflect reflection symmetric symmetry" to "mirror kaleidoscope flip",
    "crack shatter smash explode explosion destroy" to "broken fracture shatter scatter vaporize",
    "disappear vanish thanos dust fade" to "dissolve vaporize fade disintegration",
    "transition reveal appear" to "wipe dissolve fade",
    "stretch squash squish bend warp distort" to "stretch squeeze bend warp bulge",
    "sharp sharpen clear hd quality crisp" to "sharpen unsharp",
    "noise grainy dirty scratch scratches" to "grain grunge noise static",
    "stop-motion choppy lowfps fps" to "quantization frame",
    "slow delay time" to "slice echo quantization",
    "stable smooth steady" to "stabilizer smooth",
    "face head" to "face tracking",
    "typing typewriter counter number" to "text count progress timecode",
    "hologram holographic rainbow" to "iridescence spectral gradient",
    "window crystal" to "glass omino",
    "dark darken corners" to "vignette dark",
).flatMap { (words, means) -> words.split(' ').map { it to means } }.toMap()

private fun stem(word: String): String = word.lowercase().let { w ->
    when {
        w.length > 5 && w.endsWith("ing") -> w.dropLast(3)
        w.length > 4 && w.endsWith("ed") -> w.dropLast(2)
        w.length > 4 && w.endsWith("es") -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") -> w.dropLast(1)
        w.length > 4 && w.endsWith("y") -> w.dropLast(1)
        else -> w
    }
}

private val Breaks = Regex("[^\\p{L}\\p{N}]+")

internal fun EffectCatalog.describedBy(query: String, limit: Int = 24): List<EffectDefinition> {
    val words = query.lowercase().split(Breaks).filter { it.isNotEmpty() && it !in Fillers }.distinct()
    if (words.isEmpty() || words.size == 1 && words[0].length < 3) return emptyList()
    val wanted = words.map { word -> stem(word) to (Meanings[word] ?: Meanings.entries.firstOrNull { stem(it.key) == stem(word) }?.value).orEmpty().split(' ').filter { it.isNotEmpty() } }
    fun starts(text: List<String>, word: String) = text.any { it.startsWith(word) }
    return tiles.mapNotNull { effect ->
        val name = (effect.aliases + effect.name).flatMap { it.lowercase().split(Breaks) }
        val about = effect.description.lowercase().split(Breaks)
        var score = 0.0
        var met = 0
        for ((word, means) in wanted) {
            val best = maxOf(
                if (starts(name, word)) 3.0 else 0.0, if (word.length > 2 && starts(about, word)) 1.5 else 0.0,
                if (means.any { starts(name, it) }) 2.5 - 0.1 * means.indexOfFirst { starts(name, it) } else 0.0,
            )
            if (best > 0) met++
            score += best
        }
        if (met * 2 < wanted.size || score < 1.5) null else effect to score * met / wanted.size
    }.sortedWith(compareBy({ -it.second }, { it.first.name.lowercase() })).take(limit).map { it.first }
}
