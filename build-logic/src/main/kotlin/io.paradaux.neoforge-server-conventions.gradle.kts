import java.time.Instant
import java.time.ZoneOffset

// Shared by the three NeoForge mods. Keep test dependencies off the shaded runtime.
plugins {
    `java-library`
    id("com.gradleup.shadow")
}

sourceSets.test {
    java.srcDir(rootProject.file("test-support/src/neoforge/java"))
}

// CI supplies the upstream rolling version. Local builds use the checked-out
// commit, including detached HEADs, without relying on the wall clock.
val modVersion = providers.gradleProperty("version").orElse(
    providers.exec {
        workingDir(rootProject.projectDir)
        commandLine("git", "log", "-1", "--format=%ct:%H", "HEAD")
    }.standardOutput.asText.map { output ->
        val (timestamp, sha) = output.trim().split(':')
        val date = Instant.ofEpochSecond(timestamp.toLong()).atZone(ZoneOffset.UTC)
        "${date.year}.${date.monthValue}-dev-g${sha.take(12)}"
    },
).get()
require(modVersion.matches(Regex("[A-Za-z0-9][A-Za-z0-9.-]*"))) { "Invalid mod version: $modVersion" }
version = modVersion

// Keep the public VERSION constants usable without a running FML loader.
val generateModVersion = tasks.register("generateModVersion") {
    // Capture plain values so Realty's composite build can cache this action.
    val packageName = "io.paradaux." + project.name.replace("-api-plugin", "api")
    val versionText = modVersion
    val destination = layout.buildDirectory.dir("generated/sources/modVersion/java")
    inputs.property("version", versionText)
    inputs.property("package", packageName)
    outputs.dir(destination)
    doLast {
        val source = destination.get().file(packageName.replace('.', '/') + "/ModVersion.java").asFile
        source.parentFile.mkdirs()
        source.writeText("package $packageName;\n\nfinal class ModVersion { static final String VALUE = \"$versionText\"; }\n")
    }
}
sourceSets.main { java.srcDir(generateModVersion) }

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    testImplementation(project(":test-support"))
    for (alias in listOf("mariadb4j", "hikaricp", "mariadb-java-client", "mybatis-core", "mybatis-guice", "flyway-core", "flyway-mysql", "luckperms-api")) {
        testImplementation(catalog.findLibrary(alias).get())
    }
    testRuntimeOnly(project(":economy-flyway"))
    testCompileOnly(catalog.findLibrary("lombok").get())
    testAnnotationProcessor(catalog.findLibrary("lombok").get())
}

// ModDev pins Minecraft libraries strictly. Keep MariaDB4j's Commons constraints test-only.
configurations.configureEach {
    val testClasspath = name.startsWith("test")
    resolutionStrategy {
        if (testClasspath) {
            force("org.apache.commons:commons-lang3:3.14.0", "commons-io:commons-io:2.15.1")
        }
        force("org.slf4j:slf4j-api:2.0.9")
        force("org.apache.logging.log4j:log4j-api:2.22.1")
        force("org.apache.logging.log4j:log4j-core:2.22.1")
    }
}

tasks.test { useJUnitPlatform() }
tasks.processResources {
    inputs.property("modVersion", modVersion)
    filesMatching("META-INF/neoforge.mods.toml") {
        expand("modVersion" to modVersion)
    }
}

// Project consumers use the plain jar. Only the shaded artifact goes to release/.
tasks.jar { archiveClassifier.set("plain") }
tasks.assemble { dependsOn("shadowJar") }
