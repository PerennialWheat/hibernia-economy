// Shared by the three NeoForge mods. Keep test dependencies off the shaded runtime.
plugins {
    `java-library`
    id("com.gradleup.shadow")
}

version = providers.gradleProperty("version").orElse("1.0.0-neoforge").get()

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
    val modVersion = project.version.toString()
    inputs.property("modVersion", modVersion)
    filesMatching("META-INF/neoforge.mods.toml") {
        expand("modVersion" to modVersion)
    }
}

// Project consumers use the plain jar. Only the shaded artifact goes to release/.
tasks.jar { archiveClassifier.set("plain") }
tasks.assemble { dependsOn("shadowJar") }
