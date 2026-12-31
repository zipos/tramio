import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
    alias(libs.plugins.android.kmp.library)
}

kotlin {
    jvmToolchain(25)
    android {
        namespace = "app.tramio.shared"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 29
        androidResources.enable = true
        compilerOptions { jvmTarget = JvmTarget.JVM_17 }
    }
    jvm("desktop")
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "TramioKit"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.backhandler)
            implementation(libs.compose.animation)
            implementation(libs.compose.material3)
            implementation(libs.compose.resources)
            implementation(libs.maplibre.compose)
        }
        androidMain.dependencies {
            implementation(libs.activity.compose)
            implementation(libs.coroutines.android)
            implementation(libs.media3.exoplayer)
        }
        val desktopTest by getting { dependencies { implementation(kotlin("test")) } }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.coroutines.swing)
                implementation(libs.materialkolor)
                runtimeOnly("org.maplibre.compose:maplibre-compose-runtime-linux-arm64:${libs.versions.maplibre.get()}")
            }
        }
    }
}

compose.resources {
    packageOfResClass = "app.tramio.res"
}

/** Draws every screen without a window: ./gradlew :app:preview --args="build/preview [name filter] [apple|android|...]" */
tasks.register<JavaExec>("preview") {
    group = "verification"
    val main = kotlin.jvm("desktop").compilations.getByName("main")
    dependsOn(":tools:assembleContent")
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass = "app.tramio.PreviewKt"
    workingDir = rootDir
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Djava.awt.headless=true")
}

tasks.named<Test>("desktopTest") {
    dependsOn(":tools:assembleContent")
    systemProperty("content", rootDir.resolve("build/content").path)
    // The sheets alone take longer than all the others together.
    maxParallelForks = 2
}
