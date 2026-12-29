plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin { jvmToolchain(25) }

application { mainClass = "app.tramio.tools.MainKt" }

dependencies {
    implementation(project(":core"))
    testImplementation(kotlin("test"))
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    maxHeapSize = "2g"
}

/** Everything the app carries, gathered in build/content. */
val assembleContent by tasks.registering(JavaExec::class) {
    group = "build"
    val out = rootDir.resolve("build/content")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = application.mainClass
    workingDir = rootDir
    args("content", out.path)
    inputs.dir(rootDir.resolve("content")).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(out)
}
