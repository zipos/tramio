plugins {
    alias(libs.plugins.android.application)
}

/** "0.1.0", the same for both apps. */
val number = providers.fileContents(rootProject.layout.projectDirectory.file("version.xcconfig")).asText.get().substringAfter("MARKETING_VERSION = ").trim()

/** The file with the key that every build from CI is signed with. Without it, a build gets the debug key of the computer it is made on. */
val keystore = providers.environmentVariable("TRAMIO_KEYSTORE").orNull

/**
 * -Pserver=https://example.org/warsaw builds an app without a city: it gets that from there, see
 * docs/city-packs.md. Without it the app carries everything and is ten times as large.
 */
val server = providers.gradleProperty("server").orNull?.trimEnd('/')?.ifEmpty { null }

android {
    namespace = "app.tramio.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.tramio"
        minSdk = 29
        targetSdk = 37
        // 0.1.0 is 100, 1.2.3 is 10203. Builds between two releases have the number of the last one, and so install over it.
        versionCode = number.split(".").fold(0) { code, part -> code * 100 + part.toInt() }
        versionName = number + providers.gradleProperty("build").map { "+$it" }.getOrElse("")
        manifestPlaceholders += mapOf("server" to server.orEmpty(), "cleartext" to (server?.startsWith("http:") == true).toString())
        // -Pabi=arm64-v8a for a phone, x86_64 for an emulator: half the size of both together.
        providers.gradleProperty("abi").orNull?.let { ndk { abiFilters += it } }
    }
    if (keystore != null) signingConfigs.create("release") {
        storeFile = file(keystore)
        storePassword = System.getenv("TRAMIO_KEYSTORE_PASSWORD")
        keyAlias = "tramio"
        keyPassword = storePassword
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
            // Throws out what is never called, most of all from the icon and design libraries. Names stay, so that crashes can be read.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Smaller to download, at the price of a second copy on the phone.
    packaging { jniLibs.useLegacyPackaging = true; dex.useLegacyPackaging = true }
    // Recordings, tiles and pictures are compressed already, and the player wants to jump about in them.
    androidResources.noCompress += listOf("m4a", "pmtiles", "webp", "pbf", "bin")
    lint.checkReleaseBuilds = false
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(packContent) { it.out }
}

/** The app's content under assets/content/. */
abstract class PackContent : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val content: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty
    /** Paths that the app gets from its server. */
    @get:Input abstract val without: ListProperty<String>
    @get:Inject abstract val files: FileSystemOperations
    @TaskAction fun run() { files.sync { from(content) { exclude(without.get()) }; into(out.dir("content")) } }
}
val packContent = tasks.register<PackContent>("packContent") {
    dependsOn(":tools:assembleContent")
    content = rootProject.layout.projectDirectory.dir("build/content")
    // The same as in tools/Packing.kt.
    without = if (server == null) emptyList() else listOf("network.bin", "library.json", "stories/**", "map/*.pmtiles")
}

dependencies {
    implementation(project(":app"))
}
