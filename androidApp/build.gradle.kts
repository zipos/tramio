plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "app.tramio.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.tramio"
        minSdk = 29
        targetSdk = 37
        versionCode = providers.gradleProperty("build").map { it.toInt() }.getOrElse(1)
        versionName = "2.0." + versionCode
        // -Pabi=arm64-v8a for a phone, x86_64 for an emulator: half the size of both together.
        providers.gradleProperty("abi").orNull?.let { ndk { abiFilters += it } }
    }
    signingConfigs.getByName("debug") {
        // Kept in the repository, so that every build installs over the one before. Not for a store.
        storeFile = file("debug.keystore")
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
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
    @get:Inject abstract val files: FileSystemOperations
    @TaskAction fun run() { files.sync { from(content); into(out.dir("content")) } }
}
val packContent = tasks.register<PackContent>("packContent") {
    dependsOn(":tools:assembleContent")
    content = rootProject.layout.projectDirectory.dir("build/content")
}

dependencies {
    implementation(project(":app"))
}
