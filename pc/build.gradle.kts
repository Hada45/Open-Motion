plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.10.3"
}

val androidJar = (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: rootDir.resolve("../local.properties").takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("sdk.dir=") }?.substringAfter("=") ?: "${System.getProperty("user.home")}/Library/Android/sdk")
    .let { sdk -> file(sdk).resolve("platforms").listFiles().orEmpty().filter { it.resolve("android.jar").isFile }.maxByOrNull { it.name }?.resolve("android.jar") }

val androidApiJar = tasks.register<Jar>("androidApiJar") {
    destinationDirectory.set(layout.buildDirectory.dir("android-api"))
    archiveFileName.set("android-api.jar")
    if (androidJar != null) from(zipTree(androidJar)) { include("android/**") }
}
val androidApi = System.getenv("AM_ANDROID_API")?.let { files(it) } ?: files(layout.buildDirectory.file("android-api/android-api.jar")).builtBy(androidApiJar)

kotlin {
    jvmToolchain(21)
    sourceSets.main {
        kotlin.srcDir("src/standins/kotlin")
        kotlin.srcDir("../shared/kotlin")
        kotlin.srcDir(layout.buildDirectory.dir("generated/strings"))
    }
}

val runtimeStandins: SourceSet = sourceSets.create("runtimeStandins")

val portedTextPhysics = tasks.register("portedTextPhysics") {
    val source = file("../shared/kotlin/app/absentmotion/physics/TextPhysics.kt")
    val out = layout.buildDirectory.dir("generated/portedPhysics")
    inputs.file(source)
    outputs.dir(out)
    doLast {
        val body = source.readText().substringAfter("private class DeterministicRng").replace("<Body, BodyFixture>", "").replace("World<Body>", "World")
        out.get().file("PortedTextPhysics.kt").asFile.writeText("package app.absentmotion.physics.ported\n\nimport app.absentmotion.physics.*\nimport app.absentmotion.physics.rigid.*\nimport kotlin.math.*\n\nprivate class DeterministicRng$body")
    }
}
kotlin.sourceSets.test {
    kotlin.srcDir(portedTextPhysics)
    kotlin.srcDir("../ios/src/standins/kotlin/app/absentmotion/physics")
}

val generateStrings = tasks.register("generateStrings") {
    val source = file("../shared/res/values/strings.xml")
    val out = layout.buildDirectory.file("generated/strings/app/absentmotion/R.kt")
    inputs.file(source)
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
    }
}
tasks.matching { it.name == "compileKotlin" }.configureEach { dependsOn(generateStrings) }

val toolVerificationOff = findProperty("toolVerificationOff")?.toString() == "true"
val testerBuild = findProperty("testerBuild")?.toString() == "true"
val macAppName = if (testerBuild) "Open Motion Tester" else "Open Motion"
if (toolVerificationOff && gradle.startParameter.taskNames.any { name -> listOf("createDistributable", "package", "installMac", "Ampack", "setupStub", "createRelease").any { name.contains(it, ignoreCase = true) } }) {
    throw GradleException("toolVerificationOff is for ./gradlew run only: packaged builds always check tool signatures")
}

val generateBuildConfig = tasks.register("generateBuildConfig") {
    val out = layout.buildDirectory.file("generated/strings/app/absentmotion/BuildConfig.kt")
    val version = rootDir.resolve("../version.properties").takeIf { it.isFile }?.readLines()?.associate { it.substringBefore('=').trim() to it.substringAfter('=', "").trim() }.orEmpty()
    inputs.property("version", version.toString())
    inputs.property("versionName", findProperty("amVersionName")?.toString() ?: version["versionName"].orEmpty())
    inputs.property("toolVerificationOff", toolVerificationOff)
    inputs.property("testerBuild", testerBuild)
    outputs.file(out)
    doLast {
        out.get().asFile.apply { parentFile.mkdirs(); writeText("package app.absentmotion\n\nobject BuildConfig {\n    const val APPLICATION_ID = \"id.my.openmotion.app\"\n    const val FLAVOR = \"desktop\"\n    const val DEBUG = false\n    const val COMPATIBLE = false\n    const val TOOL_VERIFY_OFF = ${toolVerificationOff || testerBuild}\n    const val TESTER = $testerBuild\n    const val VERSION_NAME = \"${findProperty("amVersionName") ?: version["versionName"]}\"\n    const val VERSION_CODE = ${version["versionCode"] ?: "500"}\n}\n") }
    }
}
tasks.matching { it.name == "compileKotlin" }.configureEach { dependsOn(generateBuildConfig) }

dependencies {
    implementation("org.dyn4j:dyn4j:5.0.2")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.9.6")
    implementation("org.json:json:20250517")
    implementation("com.google.zxing:core:3.5.4")
    implementation("org.brotli:dec:0.1.2")
    implementation("net.sf.kxml:kxml2:2.3.0")
    implementation("org.jetbrains.runtime:jbr-api:1.5.0")
    if (androidJar != null || System.getenv("AM_ANDROID_API") != null) compileOnly(androidApi)
    runtimeOnly(runtimeStandins.output)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.compose.ui:ui-test-junit4-desktop:1.10.3")
}

val os = System.getProperty("os.name").lowercase()
val isWindows = os.startsWith("windows")
val isMac = os.startsWith("mac")
val isLinux = !isWindows && !isMac
val nativeName = when { isWindows -> "amdesktop.dll"; isMac -> "libamdesktop.dylib"; else -> "libamdesktop.so" }
val target = providers.gradleProperty("target").orNull
val macArch = target?.removePrefix("macos-")
val jdkArch = mapOf("x64" to "x86_64", "arm64" to "aarch64")
if (target != null && !(isMac && macArch in jdkArch)) throw GradleException("-Ptarget=$target cannot be built on this system")
if (macArch != null && System.getProperty("os.arch") != jdkArch[macArch]) throw GradleException("-Ptarget=$target needs Gradle on a ${jdkArch[macArch]} JDK 21 (JAVA_HOME; for x64 also arch -x86_64)")
val nativeDir = macArch?.let { "native-$it" } ?: "native"
val macEntitlements = file("../macos/entitlements.plist").path
val gcFlags = listOf("-XX:+UseZGC", "-XX:+ZGenerational", "-XX:MaxRAMPercentage=35", "-XX:ZUncommitDelay=30")
val appArchive = "\$APPDIR/app-${(System.currentTimeMillis() / 1000).toString(16)}.jsa"
val judgeTools = if (isMac) listOf("ffmpeg", "ffprobe").mapNotNull { name ->
    (System.getenv("PATH").orEmpty().split(File.pathSeparatorChar) + listOf("/opt/homebrew/bin", "/usr/local/bin")).map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }?.let { "am.$name" to it.absolutePath }
}.toMap() else emptyMap()

val nativeBuild = tasks.register<Exec>("nativeBuild") {
    when {
        isWindows -> commandLine("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "../windows/build.ps1")
        isMac -> commandLine(listOfNotNull("sh", "../macos/build.sh", macArch))
        else -> commandLine("sh", "../linux/build.sh")
    }
}

tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
    dependsOn(nativeBuild)
    systemProperty("am.assets", file("../shared/assets").absolutePath)
    systemProperty("am.bgmodel", file("../android/src/foss/assets/absent_bg.abg").absolutePath)
    systemProperty("am.native", file("build/$nativeDir/$nativeName").absolutePath)
    systemProperty("am.repo", file("..").absolutePath)
    systemProperty("skiko.data.path", file("build/skiko").absolutePath)
    systemProperty("apple.awt.application.name", macAppName)
    jvmArgs(gcFlags + "-Dsun.net.http.allowRestrictedHeaders=true")
    System.getenv("AM_DATA")?.let { systemProperty("am.data", it) }
    System.getenv("AM_LOG")?.let { systemProperty("am.log", it) }
}

compose.desktop {
    application {
        mainClass = "app.absentmotion.pc.MainKt"
        nativeDistributions {
            if (!isWindows) targetFormats(if (isMac) org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg else org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb)
            packageName = if (isMac) macAppName else "OpenMotion"
            packageVersion = rootDir.resolve("../version.properties").readLines().first { it.startsWith("versionName=") }.substringAfter('=').trim()
            jvmArgs += gcFlags + "-Dapple.awt.application.name=$macAppName" + "-Dsun.net.http.allowRestrictedHeaders=true"
            if (isMac && macArch == null) jvmArgs += "-XX:SharedArchiveFile=\$APPDIR/app.jsa"
            if (isWindows) jvmArgs += listOf("-XX:SharedArchiveFile=$appArchive", "-XX:+AutoCreateSharedArchive", "-XX:+VerifySharedSpaces", "-Dam.cdsArchive=$appArchive")
            modules("jdk.localedata", "jdk.management")
            macOS {
                bundleID = if (testerBuild) "app.absentmotion.tester" else "app.absentmotion.desktop"
                minimumSystemVersion = "11.0"
                iconFile.set(file("../macos/AbsentMotion.icns"))
                infoPlist {
                    extraKeysRawXml = "<key>NSCameraUsageDescription</key><string>AbsentMotion uses the camera to take photos and record videos for your project.</string><key>NSMicrophoneUsageDescription</key><string>AbsentMotion uses the microphone to record sound with your videos.</string><key>NSLocalNetworkUsageDescription</key><string>AbsentMotion uses your Wi-Fi to send projects between your phone and this computer.</string>"
                }
                fileAssociation("application/x-absentmotion-project", "absproj", "AbsentMotion project")
                fileAssociation("application/x-absentmotion-project", "amproj", "AbsentMotion project")
                fileAssociation("text/xml", "xml", "AbsentMotion scene")
            }
            if (!isMac) vendor = "Open Motion"
            windows {
                iconFile.set(file("../windows/OpenMotion.ico"))
            }
            linux {
                packageName = "absentmotion"
                iconFile.set(file("../linux/AbsentMotion.png"))
                shortcut = true
                menuGroup = "AudioVideo;Video"
                appCategory = "video"
                debMaintainer = "noreply@absentmotion.invalid"
                fileAssociation("application/x-absentmotion-project", "absproj", "AbsentMotion project")
                fileAssociation("application/x-absentmotion-project", "amproj", "AbsentMotion project")
                fileAssociation("text/xml", "xml", "AbsentMotion scene")
            }
            appResourcesRootDir.set(project.layout.buildDirectory.dir("app-resources"))
        }
    }
}

val prepareResources = tasks.register<Sync>("prepareResources") {
    dependsOn(nativeBuild)
    into(layout.buildDirectory.dir("app-resources/common"))
    from("../shared/assets") { into("assets"); exclude("effects/thumb/*.hero.avif") }
    from("../android/src/foss/assets/absent_bg.abg") { into("assets") }
    from("../shared/res") { into("res"); include("values*/strings.xml") }
    from("build/$nativeDir/$nativeName")
    if (isWindows) from("build/native") { include("icudtl.dat") }
}
tasks.matching { it.name == "createDistributable" || it.name.startsWith("prepareAppResources") }.configureEach { dependsOn(prepareResources) }
tasks.matching { Regex("create(Release)?Distributable|package(Release)?(Dmg|Msi|Deb|Exe|Pkg|Rpm)").matches(it.name) }.configureEach { outputs.upToDateWhen { false } }
val setupDir = layout.buildDirectory.dir("setup-stub")
val setupNameArgs = if (testerBuild) arrayOf("-DefaultName", "Open Motion Tester", "-UpgradeCode", "{B8D5F023-9C46-4A7E-AD32-6F9B2E4C7A15}") else arrayOf("-DefaultName", "Open Motion", "-UpgradeCode", "{A7C4E912-8B35-4F6D-9C21-5E8A1D3B6F04}")
val appVersion = rootDir.resolve("../version.properties").readLines().first { it.startsWith("versionName=") }.substringAfter('=').trim()
val setupStub = tasks.register<Exec>("setupStub") {
    onlyIf { isWindows }
    outputs.upToDateWhen { false }
    commandLine("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "../windows/setup/build.ps1", "-StubOnly", "-Version", appVersion, "-Out", setupDir.get().asFile.path, *setupNameArgs)
}
if (isWindows) tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
    dependsOn(setupStub)
    if (targetFormat == org.jetbrains.compose.desktop.application.dsl.TargetFormat.AppImage) {
        freeArgs.addAll("--app-content", setupDir.get().file("OpenMotionSetup.exe").asFile.path)
        doLast { setupDir.get().file("OpenMotion.exe").asFile.copyTo(destinationDir.get().file("OpenMotion/OpenMotion.exe").asFile, overwrite = true) }
    }
}
tasks.register<Exec>("packageAmpack") {
    onlyIf { isWindows }
    dependsOn("createDistributable")
    commandLine("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "../windows/setup/build.ps1", "-Version", appVersion,
        "-App", layout.buildDirectory.dir("compose/binaries/main/app/OpenMotion").get().asFile.path, "-Out", layout.buildDirectory.dir("compose/binaries/main/ampack").get().asFile.path, *setupNameArgs)
}
tasks.matching { it.name == "createRuntimeImage" }.configureEach {
    inputs.property("javaHome", System.getProperty("java.home"))
    if (!isMac || macArch != null) doLast {
        val runtime = layout.buildDirectory.dir("compose/tmp/main/runtime").get().asFile
        fun archives() = runtime.walk().filter { it.name.startsWith("classes") && it.extension == "jsa" }.toList()
        archives().forEach { it.setWritable(true); it.delete() }
        if (isWindows) {
            fun unsigned(file: File): Pair<ByteArray, Boolean> {
                val bytes = file.readBytes()
                fun int(at: Int, count: Int = 4) = (0 until count).sumOf { (bytes[at + it].toInt() and 0xff) shl (8 * it) }
                val optional = int(0x3C) + 24
                val security = optional + if (int(optional, 2) == 0x20b) 144 else 128
                val size = int(security + 4)
                val body = bytes.copyOf(if (size > 0) int(security) else bytes.size)
                (0 until 4).forEach { body[optional + 64 + it] = 0 }
                (0 until 8).forEach { body[security + it] = 0 }
                return body to (size > 0)
            }
            val bin = runtime.resolve("bin")
            val jdkBin = File(System.getProperty("java.home"), "bin")
            val replaced = bin.walk().filter { it.isFile && it.extension.equals("dll", ignoreCase = true) }.filter { dll ->
                val source = jdkBin.resolve(dll.relativeTo(bin).path)
                val (body, signed) = unsigned(dll)
                if (signed || !source.isFile) return@filter false
                val (signedBody, hasSignature) = unsigned(source)
                if (!hasSignature) return@filter false
                check(signedBody.size - body.size in 0..7 && signedBody.copyOf(body.size).contentEquals(body) && signedBody.drop(body.size).all { it == 0.toByte() }) {
                    "$source differs from $dll by more than its signature: the runtime image does not come from this JDK"
                }
                dll.setWritable(true)
                source.copyTo(dll, overwrite = true)
                true
            }.toList()
            logger.lifecycle("signed runtime DLLs: ${replaced.size} taken from $jdkBin")
        }
        val name = if (isWindows) "java.exe" else "java"
        val java = File(System.getProperty("java.home"), "bin/$name").copyTo(runtime.resolve("bin/$name"), overwrite = true)
        java.setExecutable(true)
        val exit = try {
            ProcessBuilder(listOf(java.path) + gcFlags + "-Xshare:dump").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()
        } finally { java.delete() }
        val base = archives().firstOrNull()
        logger.lifecycle("start-up archive: " + (base?.let { "${it.relativeTo(runtime)}, ${it.length() / 1_000_000} MB" } ?: "not made (java exit $exit)"))
    }
}
if (macArch != null) tasks.matching { it.name == "createDistributable" }.configureEach {
    doLast {
        val app = layout.buildDirectory.dir("compose/binaries/main/app/$macAppName.app").get().asFile
        check(ProcessBuilder("codesign", "--force", "--deep", "--entitlements", macEntitlements, "-s", "-", app.path).inheritIO().start().waitFor() == 0)
    }
}

val renderCheck = tasks.register<JavaExec>("renderCheck") {
    dependsOn(nativeBuild, tasks.named("classes"))
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "app.absentmotion.pc.MainKt"
    args("--render-check")
    systemProperty("java.awt.headless", "true")
    systemProperty("am.assets", file("../shared/assets").absolutePath)
    systemProperty("am.bgmodel", file("../android/src/foss/assets/absent_bg.abg").absolutePath)
    systemProperty("am.native", file("build/$nativeDir/$nativeName").absolutePath)
    systemProperty("am.repo", file("..").absolutePath)
    systemProperty("am.output", file("build").absolutePath)
}

val sceneCheck = tasks.register<JavaExec>("sceneCheck") {
    dependsOn(nativeBuild, tasks.named("classes"))
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "app.absentmotion.pc.MainKt"
    args("--scene-check")
    systemProperty("java.awt.headless", "true")
    systemProperty("am.assets", file("../shared/assets").absolutePath)
    systemProperty("am.bgmodel", file("../android/src/foss/assets/absent_bg.abg").absolutePath)
    systemProperty("am.native", file("build/$nativeDir/$nativeName").absolutePath)
    systemProperty("am.repo", file("..").absolutePath)
    systemProperty("am.output", file("build").absolutePath)
}

tasks.test {
    forkEvery = 25
    maxHeapSize = "2g"
    jvmArgs("-Dsun.net.http.allowRestrictedHeaders=true")
    testLogging.quiet.events(org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED)
    systemProperty("user.home", layout.buildDirectory.dir("test-home").get().asFile.absolutePath)
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    systemProperty("am.onboarding", "done")
    systemProperty("am.systemDark", "false")
    systemProperty("am.whatsNew", "off")
    systemProperty("am.fontOffer", "off")
    systemProperty("am.preload", "off")
    systemProperty("am.shell", "off")
    systemProperty("am.data", layout.buildDirectory.dir("test-data").get().asFile.absolutePath)
    dependsOn(nativeBuild)
    inputs.file(layout.buildDirectory.file("$nativeDir/$nativeName"))
    inputs.dir("../shared/assets").withPropertyName("sharedAssets").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("../shared/res").withPropertyName("sharedRes").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("../testdata").withPropertyName("testData").withPathSensitivity(PathSensitivity.RELATIVE)
    listOf("ALIGHT_REPO", "ALIGHT_STILLS", "ALIGHT_TEST_IMAGE", "ALIGHT_LOOK_OUT", "ALIGHT_GLOW_CAPTURES", "AM_REAL_DOWNLOADS").forEach { name ->
        inputs.property(name, providers.environmentVariable(name).orElse(""))
    }
    outputs.upToDateWhen { System.getenv("ALIGHT_GLOW_CAPTURES").isNullOrBlank() && (System.getenv("ALIGHT_STILLS").isNullOrBlank() || System.getenv("ALIGHT_TEST_IMAGE").isNullOrBlank()) }
    val alightRender = providers.systemProperty("am.alightRender")
    listOf("am.alightRender", "am.out", "am.size", "am.fps", "am.pngTimes").forEach { name ->
        providers.systemProperty(name).orNull?.let { systemProperty(name, it) }
    }
    outputs.upToDateWhen { !alightRender.isPresent }
    outputs.doNotCacheIf("Alight render writes to the requested output directory") { alightRender.isPresent }
    systemProperty("am.native", layout.buildDirectory.file("$nativeDir/$nativeName").get().asFile.absolutePath)
    systemProperties(judgeTools)
    listOf("fixtureItems", "fixtureFeed", "effectThumbs", "effectThumbsOut", "effectPhotos", "modderPack", "modderPackOut").forEach { name -> providers.gradleProperty(name).orNull?.let { systemProperty("am.$name", it) } }
    val modderPack = providers.gradleProperty("modderPack")
    outputs.upToDateWhen { !modderPack.isPresent }
    systemProperty("am.assets", file("../shared/assets").absolutePath)
    systemProperty("am.bgmodel", file("../android/src/foss/assets/absent_bg.abg").absolutePath)
    systemProperty("am.repo", file("..").absolutePath)
    systemProperty("skiko.data.path", layout.buildDirectory.dir("skiko").get().asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
    systemProperty("skiko.renderApi", "SOFTWARE")
    providers.systemProperty("am.videos").orNull?.let { systemProperty("am.videos", it); systemProperty("java.awt.headless", "false") }
}

tasks.named<Jar>("jar") { from(runtimeStandins.output) }
tasks.processResources { from("../windows/OpenMotion.ico") }

tasks.register("installMac") {
    onlyIf { isMac }
    dependsOn("createDistributable")
    doLast {
        val built = layout.buildDirectory.dir("compose/binaries/main/app/$macAppName.app").get().asFile
        val app = File(providers.gradleProperty("installDir").getOrElse("/Applications"), "$macAppName.app")
        if (ProcessHandle.allProcesses().anyMatch { it.info().command().orElse("").startsWith(app.path + "/") }) throw GradleException("Quit $macAppName first: ${app.path} is running")
        fun run(vararg command: String) = check(ProcessBuilder(*command).inheritIO().start().waitFor() == 0) { command.joinToString(" ") }
        run("rm", "-rf", app.path)
        run("ditto", built.path, app.path)
        val launcher = app.resolve("Contents/MacOS/$macAppName")
        val archive = app.resolve("Contents/app/app.jsa")
        val list = layout.buildDirectory.file("cds/classes.lst").get().asFile.apply { parentFile.mkdirs(); delete() }
        fun launch(options: String) = ProcessBuilder(launcher.path, "--warmup").apply { environment()["JAVA_TOOL_OPTIONS"] = options }
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()
        launch("-XX:DumpLoadedClassList=${list.path}")
        if (list.length() > 0) launch("-Xshare:dump -XX:SharedClassListFile=${list.path} -XX:SharedArchiveFile=${archive.path}")
        run("codesign", "--force", "--deep", "--entitlements", macEntitlements, "-s", "-", app.path)
        logger.lifecycle("installMac: ${app.path}, " + if (archive.isFile) "start-up archive ${archive.length() / 1_000_000} MB" else "no start-up archive")
    }
}

