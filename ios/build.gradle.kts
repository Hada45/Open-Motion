plugins {
    kotlin("multiplatform") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

val nativeOut = providers.gradleProperty("amNativeOut").getOrElse(rootDir.resolve("build/native").path)

val pcStandins = listOf(
    "engine/DeskEngineThread.kt", "engine/DeskInterpolation.kt", "engine/DeskMosh.kt",
    "export/DeskExportStore.kt", "export/DeskVideoExport.kt", "export/DeskExportRun.kt", "export/DeskExportVerify.kt", "export/DeskAudioExport.kt",
    "audio/DeskPcmDecoder.kt", "audio/DeskAudioEngine.kt",
    "ai/DeskBackgroundRemoval.kt", "desk/DeskProbe.kt", "fonts/DeskTextLayout.kt",
    "ui/tutorial/DeskGrip.kt", "ui/camera/DeskCameraSource.kt", "media/MediaEngine.kt", "media/FfampEngine.kt", "media/DeskFrameReader.kt",
    "platform/DeskCompress.kt", "platform/DeskTools.kt", "media/DeskGifVideo.kt",
    "ai/DeskAiNative.kt", "ai/DeskFaces.kt", "ai/DeskSubjects.kt", "ai/DeskReverse.kt", "ai/DeskVideoMatte.kt", "ai/DeskAiVideo.kt", "ai/DeskClipSmooth.kt",
)
val syncPcStandins = tasks.register<Sync>("syncPcStandins") {
    from("../pc/src/standins/kotlin/app/absentmotion") { include(pcStandins) }
    filesMatching("media/FfampEngine.kt") {
        var skipping = false
        filter { line ->
            val skip = skipping || line.startsWith("internal object FfampNative")
            skipping = skip && line != "}"
            if (skip) null else line
        }
    }
    filesMatching("media/FfampEngine.kt") { filter { it.replace("if (app.absentmotion.export.EncoderGuard.prepare()) FfampNative.disableSystemEncoder()", "").replace("finally { app.absentmotion.export.EncoderGuard.finish() }", "finally { }") } }
    filesMatching("media/FfampEngine.kt") { filter { line -> if ("org.jetbrains.skia.ImageInfo" in line) null else if ("org.jetbrains.skia.Image.makeRaster" in line) "        return null" else line } }
    filesMatching("ai/DeskBackgroundRemoval.kt") { filter { bridgedExternals(it, "BackgroundRemovalJni") } }
    filesMatching("ai/DeskAiNative.kt") { filter { bridgedExternals(it, "DeskAiNativeJni") } }
    filesMatching("ai/DeskSubjects.kt") { filter { it.replace("!DeskOs.mac || ", "") } }
    filesMatching("**/*.kt") { filter { it.replace(Regex("^(\\s*)internal "), "$1") } }
    filesMatching("**/*.kt") { filter { it.replace("object : LinkedHashMap<", "object : app.absentmotion.ios.AccessMap<") } }
    filesMatching(listOf("export/DeskExportStore.kt", "export/DeskVideoExport.kt")) {
        filter {
            it.replace("val root = base.resolve(AppFolder)", "val root = base")
                .replace("return if (local.startsWith(\"/\")) local else \"~/\$local\"", "return \"AbsentMotion/Exports\"")
                .replace("absoluteFile.parentFile.", "absoluteFile.parentFile!!.")
                .replace("temp.absoluteFile.parentFile.let", "temp.absoluteFile.parentFile!!.let")
                .replace("File(System.getProperty(\"user.home\"))", "File(System.getProperty(\"user.home\").orEmpty())")
                .replace("ProcessHandle.of(pid).map { it.isAlive }.orElse(false)", "pid == android.os.Process.myPid().toLong()")
                .replace("ProcessHandle.current().pid()", "android.os.Process.myPid().toLong()")
        }
    }
    from("../pc/src/main/kotlin/app/absentmotion/pc/engine") { include("VideoSource.kt"); into("pcengine") }
    into(layout.buildDirectory.dir("generated/pc/app/absentmotion"))
    outputs.upToDateWhen { false }
    doLast {
        destinationDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val text = f.readText()
            if ("@Synchronized" in text) f.writeText(lockedBodies(text))
        }
    }
}

fun closing(text: String, open: Int): Int {
    val stack = ArrayList<Char>()
    var i = open
    while (i < text.length) {
        val c = text[i]
        val inString = stack.lastOrNull() == '"'
        when {
            inString && c == '\\' -> i++
            inString && c == '$' && text.getOrNull(i + 1) == '{' -> { stack += '{'; i++ }
            inString && c == '"' -> { stack.removeAt(stack.lastIndex); if (stack.isEmpty()) return i }
            inString -> Unit
            c == '/' && text.getOrNull(i + 1) == '/' -> i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
            c == '/' && text.getOrNull(i + 1) == '*' -> i = text.indexOf("*/", i) + 1
            c == '\'' -> i = text.indexOf('\'', i + if (text[i + 1] == '\\') 3 else 2)
            c == '"' -> if (text.startsWith("\"\"\"", i)) i = text.indexOf("\"\"\"", i + 3) + 2 else stack += '"'
            c == '{' || c == '(' || c == '[' -> stack += c
            c == '}' || c == ')' || c == ']' -> { stack.removeAt(stack.lastIndex); if (stack.isEmpty()) return i }
        }
        i++
    }
    error("unbalanced from $open")
}

fun lockedBodies(source: String): String {
    var text = source
    while (true) {
        val at = Regex("@Synchronized\\b\\s*").find(text) ?: return text
        val topLevel = at.range.first == 0 || text[at.range.first - 1] == '\n'
        val lock = if (topLevel) "SynchronizedFile" else "this"
        if (topLevel && "private object SynchronizedFile" !in text) text += "\nprivate object SynchronizedFile\n"
        text = text.removeRange(at.range)
        val fn = Regex("\\bfun\\b").find(text, at.range.first) ?: error("no fun after @Synchronized")
        val params = text.indexOf('(', fn.range.last)
        var i = closing(text, params) + 1
        while (text[i] != '=' && text[i] != '{') i = if (text[i] == '(') closing(text, i) + 1 else i + 1
        if (text[i] == '{') {
            val end = closing(text, i)
            text = text.substring(0, i) + "{ synchronized($lock) {" + text.substring(i + 1, end) + "} }" + text.substring(end + 1)
        } else {
            var end = i + 1
            while (text[end].isWhitespace()) end++
            var depth = 0
            while (end < text.length) {
                val c = text[end]
                if (c == '(' || c == '{' || c == '[' || c == '"') { end = closing(text, end) + 1; continue }
                if (c == '\n' && depth == 0) {
                    val next = text.substring(end + 1).trimStart(' ')
                    if (!(next.startsWith(".") || next.startsWith("?.") || next.startsWith("?:") || next.startsWith("&&") || next.startsWith("||"))) break
                }
                end++
            }
            text = text.substring(0, i + 1) + " synchronized($lock) {" + text.substring(i + 1, end) + " }" + text.substring(end)
        }
    }
}

val missingNative = Regex("""external fun ([^\n]*?)\s*$""", RegexOption.MULTILINE)
val bridgedShared = mapOf(
    "app/absentmotion/audio/FxRack.kt" to "NativeFxJni", "app/absentmotion/ai/Captions.kt" to "WhisperJni", "app/absentmotion/ai/NoiseReduction.kt" to "NoiseReductionJni",
    "app/absentmotion/ai/AiNative.kt" to "AiNativeJni", "app/absentmotion/media/FaceDetector.kt" to "FaceDetectorJni", "app/absentmotion/media/MotionTracker.kt" to "MotionTrackerJni", "app/absentmotion/media/ObjectTracker.kt" to "ObjectTrackerJni",
    "app/absentmotion/tools/custom/ToolJs.kt" to "ToolJsNative", "app/absentmotion/tools/PyEngine.kt" to "PyJni",
)
fun bridgedExternals(text: String, target: String): String = missingNative.replace(text) { m ->
    val sig = m.groupValues[1]
    val args = sig.substringAfter('(').substringBeforeLast(')').split(',').filter { it.isNotBlank() }.joinToString(", ") { it.substringBefore(':').trim() }
    "fun $sig${if (sig.endsWith(")")) ": Unit" else ""} = $target.${sig.substringBefore('(')}($args)"
}
fun withoutExternals(text: String): String = missingNative.replace(text) { "fun ${it.groupValues[1]}${if (it.groupValues[1].endsWith(")")) ": Unit" else ""} = throw UnsupportedOperationException(\"This part has no iOS version yet\")" }

val sharedPatches = mapOf(
    "object : LinkedHashMap<" to "object : app.absentmotion.ios.AccessMap<",
    ".stackTrace.firstOrNull()" to ".jvmStackTrace.firstOrNull()",
    "matchEntire(share.rawPath)" to "matchEntire(share.rawPath.orEmpty())",
    "f.toURI().rawPath.trimEnd" to "f.toURI().rawPath.orEmpty().trimEnd",
)

val swiftNames = listOf(
    Triple("app/absentmotion/model/DrawingModel.kt", "class Stroke(", "DrawnStroke"), Triple("app/absentmotion/ui/editor/EditorMenus.kt", "class BackgroundChoice(", "EditorBackgroundChoice"),
    Triple("app/absentmotion/export/ExportChoices.kt", "class Choice<", "ExportChoice"), Triple("app/absentmotion/ai/AiVideo.kt", "class VideoJob(", "AiVideoJob"),
    Triple("app/absentmotion/export/ExportOptions.kt", "class AudioCodec(", "ExportAudioCodec"), Triple("app/absentmotion/ui/home/NewProjectSheet.kt", "class Form(", "ProjectForm"),
    Triple("app/absentmotion/model/Styling.kt", "class StrokeStyle(", "LayerStrokeStyle"), Triple("app/absentmotion/library/CrashDetails.kt", "class Snapshot(", "CrashSnapshot"),
).groupBy { it.first }

val lockedShared = tasks.register("lockedShared") {
    val logic = layout.buildDirectory.dir("generated/logic")
    val into = layout.buildDirectory.dir("generated/shared")
    val extractor = file("shared_logic.py").path
    inputs.dir(file("../shared/kotlin"))
    outputs.dir(into)
    outputs.upToDateWhen { false }
    doLast {
        val from = logic.get().asFile
        from.deleteRecursively()
        check(ProcessBuilder("python3", extractor, from.path).inheritIO().start().waitFor() == 0) { "shared_logic.py failed" }
        val out = into.get().asFile
        out.deleteRecursively()
        from.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val relative = f.relativeTo(from).path
            val text = f.readText()
            val named = swiftNames[relative].orEmpty().fold(text) { t, (_, at, name) -> t.replace(Regex("(?m)^((?:data |enum |internal )*)" + Regex.escape(at)), "@kotlin.native.ObjCName(\"$name\") $1" + at) }
            val fixed = sharedPatches.entries.fold(named.replace(Regex("@JvmInline\\s+value class"), "data class")) { t, (a, b) -> t.replace(a, b) }
            val patched = bridgedShared[relative]?.let { bridgedExternals(fixed, it) } ?: withoutExternals(fixed)
            File(out, f.relativeTo(from).path).apply { parentFile.mkdirs(); writeText(if ("@Synchronized" in patched) lockedBodies(patched) else patched) }
        }
    }
}

kotlin {
    listOf(iosSimulatorArm64() to "iphonesimulator", iosArm64() to "iphoneos").forEach { (target, sdk) ->
        target.compilations.getByName("main").cinterops.create("amengine") {
            definitionFile.set(file("src/nativeInterop/cinterop/amengine.def"))
            includeDirs(file("native"), file("native/jni"), file("../shared/cpp"))
        }
        target.binaries.framework {
            baseName = "AmApp"
            isStatic = false
            linkerOpts("-F$nativeOut/$sdk", "-framework", "AmEngine")
            freeCompilerArgs += "-Xbinary=sourceInfoType=libbacktrace"
        }
    }
    compilerOptions.freeCompilerArgs.addAll("-Xallow-kotlin-package", "-Xexpect-actual-classes", "-opt-in=kotlin.experimental.ExperimentalObjCName")
    sourceSets.iosMain {
        kotlin.srcDir("src/standins/kotlin")
        kotlin.srcDir(lockedShared.map { layout.buildDirectory.dir("generated/shared").get() })
        kotlin.srcDir(layout.buildDirectory.dir("generated/strings"))
        kotlin.srcDir(syncPcStandins.map { layout.buildDirectory.dir("generated/pc").get() })
        dependencies {
            implementation("org.jetbrains.compose.runtime:runtime:1.10.3")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }
    }
}

val generateStrings = tasks.register("generateStrings") {
    val source = file("../shared/res/values/strings.xml")
    val out = layout.buildDirectory.file("generated/strings/app/absentmotion/R.kt")
    inputs.file(source)
    inputs.file("../shared/kotlin/app/absentmotion/ui/theme/Am.kt")
    inputs.file("swift_names.py")
    outputs.dir("App/AbsentMotion/Generated")
    outputs.file(out)
    doLast {
        val text = source.readText()
        val names = Regex("<(string|plurals)\\s+name=\"([^\"]+)\"").findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()
        val strings = names.filter { it.first == "string" }.map { it.second }.distinct()
        val plurals = names.filter { it.first == "plurals" }.map { it.second }.distinct()
        val body = StringBuilder("package app.absentmotion\n\nobject R {\n    object string {\n")
        strings.forEachIndexed { i, n -> body.append("        const val $n = ${0x7f100000 + i}\n") }
        body.append("    }\n    object plurals {\n")
        plurals.forEachIndexed { i, n -> body.append("        const val $n = ${0x7f110000 + i}\n") }
        body.append("    }\n    object drawable {\n        const val ic_notification = 0x7f080000\n    }\n}\n\nobject RNames {\n    val strings = arrayOf(")
        body.append(strings.joinToString(",") { "\"$it\"" }).append(")\n    val plurals = arrayOf(").append(plurals.joinToString(",") { "\"$it\"" }).append(")\n}\n")
        out.get().asFile.apply { parentFile.mkdirs(); writeText(body.toString()) }
        check(ProcessBuilder("python3", file("swift_names.py").path).inheritIO().start().waitFor() == 0) { "swift_names.py failed" }
    }
}

val toolVerificationOff = providers.gradleProperty("toolVerificationOff").orNull == "true"
gradle.taskGraph.whenReady {
    if (toolVerificationOff && allTasks.any { it.project == project && (it.name.contains("Release", ignoreCase = true) || it.name.contains("IosArm64", ignoreCase = true)) }) {
        throw GradleException("toolVerificationOff is for debug builds only: release builds always check tool signatures")
    }
}

val generateBuildConfig = tasks.register("generateBuildConfig") {
    val out = layout.buildDirectory.file("generated/strings/app/absentmotion/BuildConfig.kt")
    val version = rootDir.resolve("../version.properties").readLines().associate { it.substringBefore('=').trim() to it.substringAfter('=', "").trim() }
    inputs.property("version", version.toString())
    inputs.property("toolVerificationOff", toolVerificationOff)
    val versionName = findProperty("amVersionName")?.toString() ?: version["versionName"]
    val versionCode = findProperty("amVersionCode")?.toString() ?: version["versionCode"] ?: "500"
    inputs.property("versionName", versionName.orEmpty())
    inputs.property("versionCode", versionCode)
    outputs.file(out)
    doLast {
        out.get().asFile.apply { parentFile.mkdirs(); writeText("package app.absentmotion\n\nobject BuildConfig {\n    const val APPLICATION_ID = \"app.absentmotion\"\n    const val FLAVOR = \"ios\"\n    const val DEBUG = false\n    const val COMPATIBLE = false\n    const val TOOL_VERIFY_OFF = $toolVerificationOff\n    const val TESTER = false\n    const val VERSION_NAME = \"$versionName\"\n    const val VERSION_CODE = $versionCode\n}\n") }
    }
}
tasks.matching { it.name.startsWith("compileKotlinIos") || it.name.endsWith("KotlinMetadata") }.configureEach { dependsOn(generateStrings, generateBuildConfig) }
