plugins {
    alias(libs.plugins.kmp)
    alias(libs.plugins.ksp)
    alias(libs.plugins.serialization)
    alias(libs.plugins.detekt)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvm()
    jvmToolchain(21)
    sourceSets {
        commonMain.dependencies {
            implementation(libs.json)
            implementation(libs.ktor.client)
            implementation(libs.coroutines)
            implementation(libs.room.runtime)
            implementation(libs.sqlite.bundled)
        }
        jvmMain {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.ktor.java)
                implementation(libs.compose.material)
                implementation(libs.actron.compose)
                implementation(libs.actron.decompose)
                implementation(libs.decompose.core)
                implementation(libs.decompose.compose)
                implementation(libs.coroutines.swing)
                implementation(libs.jna.platform)
            }
        }
        jvmTest {
            resources.srcDir("examples")
            resources.srcDir("schemas")
            dependencies {
                implementation(libs.kotlin.psi)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.mock)
            implementation(libs.actron.statechart)
            implementation(libs.actron.test)
        }
    }
}

val ktlint = configurations.create("ktlint")
dependencies {
    ktlint(libs.ktlint)
    add("kspJvm", libs.room.compiler)
}

ksp {
    arg(
        "room.schemaLocation",
        layout.projectDirectory
            .dir("schemas")
            .asFile.path,
    )
}
tasks.register<JavaExec>("ktlintCheck") {
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    args("src/**/*.kt", "*.gradle.kts")
}

tasks.register<JavaExec>("fixtureCli") {
    group = "application"
    description = "Generate the deterministic, synthetic-fixture Music Discovery ZIP"
    val target =
        kotlin.targets
            .getByName("jvm")
            .compilations
            .getByName("main")
    dependsOn(target.compileTaskProvider)
    classpath = files(target.output.allOutputs, configurations.getByName("jvmRuntimeClasspath"))
    mainClass.set("music.discovery.MainKt")
    args(providers.gradleProperty("output").getOrElse("build/discovery.zip"))
}

tasks.register<JavaExec>("ktlintFormat") {
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    args("-F", "src/**/*.kt", "*.gradle.kts")
}

detekt {
    buildUponDefaultConfig = true
    source.setFrom("src/commonMain/kotlin", "src/jvmMain/kotlin", "src/commonTest/kotlin", "src/jvmTest/kotlin")
}

tasks.register<JavaExec>("validateSnapshot") {
    group = "application"
    description = "Validate a supplied nomination snapshot against its declared manifest"
    val compilation =
        kotlin.targets
            .getByName("jvm")
            .compilations
            .getByName("main")
    dependsOn(compilation.compileTaskProvider)
    classpath = files(compilation.output.allOutputs, configurations.getByName("jvmRuntimeClasspath"))
    mainClass.set("music.discovery.SnapshotCliKt")
    providers.gradleProperty("snapshot").orNull?.let { args(it) }
}

tasks.register<JavaExec>("generateArchive") {
    group = "application"
    description = "Generate a ZIP from local nomination, recipe and observation JSON"
    val compilation =
        kotlin.targets
            .getByName("jvm")
            .compilations
            .getByName("main")
    dependsOn(compilation.compileTaskProvider)
    classpath = files(compilation.output.allOutputs, configurations.getByName("jvmRuntimeClasspath"))
    mainClass.set("music.discovery.ArchiveCliKt")
    args(
        providers.gradleProperty("archive").getOrElse("examples/demo/nomination-archive.json"),
        providers.gradleProperty("recipe").getOrElse("examples/demo/recipe.json"),
        providers.gradleProperty("observations").getOrElse("examples/demo/observations.json"),
        providers.gradleProperty("archiveOutput").getOrElse("build/archive-discovery.zip"),
    )
    if (providers.gradleProperty("allowPartial").orNull == "true") {
        args("--allow-partial")
    }
}

compose.desktop.application {
    mainClass = "music.discovery.desktop.DesktopKt"
    nativeDistributions {
        modules("java.net.http", "java.xml", "jdk.httpserver")
    }
}

tasks.register<JavaExec>("discoverCsv") {
    group = "application"
    description = "Review online recording matches and export a CSV, JSON or ZIP"
    val compilation =
        kotlin.targets
            .getByName("jvm")
            .compilations
            .getByName("main")
    dependsOn(compilation.compileTaskProvider)
    classpath = files(compilation.output.allOutputs, configurations.getByName("jvmRuntimeClasspath"))
    mainClass.set("music.discovery.DiscoveryCliKt")
    standardInput = System.`in`
    providers.gradleProperty("csvInput").orNull?.let { args(it) }
    providers.gradleProperty("discoveryOutput").orNull?.let { args(it) }
}

tasks.register<JavaExec>("keychainSmoke") {
    group = "verification"
    description = "Round trip a synthetic secret in an explicitly supplied temporary macOS Keychain"
    val target = kotlin.targets.getByName("jvm")
    val compilation = target.compilations.getByName("test")
    dependsOn(compilation.compileTaskProvider)
    classpath =
        files(
            compilation.output.allOutputs,
            target.compilations
                .getByName("main")
                .output.allOutputs,
            configurations.getByName("jvmTestRuntimeClasspath"),
        )
    mainClass.set("music.discovery.credential.KeychainSmokeKt")
}
