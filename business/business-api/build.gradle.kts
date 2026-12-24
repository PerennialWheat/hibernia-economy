plugins {
    `java-library`
    `maven-publish`
    id("io.paradaux.jvm-conventions") // Java 25 toolchain + UTF-8 / release=25 JavaCompile
    id("io.paradaux.published-library-conventions")
}

group = "io.paradaux"
version = providers.gradleProperty("businessApiVersion").orElse("4.0.0-SNAPSHOT").get()
description = "Business API"

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<Jar>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.withType<Javadoc> {
    options.encoding = "UTF-8"
    isFailOnError = false
}

repositories {
    mavenCentral()
    maven {
        name = "ParadauxReleases"
        url = uri("https://repo.paradaux.io/releases")
        mavenContent { releasesOnly() }
    }
    maven {
        name = "ParadauxSnapshots"
        url = uri("https://repo.paradaux.io/snapshots")
        mavenContent { snapshotsOnly() }
    }
}

dependencies {
    // NEOFORGE PORT: the public API is platform-neutral (no Paper/Bukkit types).
    compileOnly(libs.hibernia.framework)
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    compileOnly(libs.jetbrains.annotations)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.assertj.core)
    testImplementation(libs.hibernia.framework)
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])

            groupId = project.group.toString()
            artifactId = "business-api"
            version = project.version.toString()

            pom {
                name.set("business-api")
                description.set("Public API for the DemocracyCraft Business plugin.")
                url.set("https://repo.paradaux.io")
                licenses {
                    license {
                        name.set("AGPL-3.0-or-later")
                        url.set("https://www.gnu.org/licenses/agpl-3.0.en.html")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("rian")
                        name.set("RA-an Errity")
                    }
                }
                scm {
                    url.set("https://github.com/DemocracyCraft/Business")
                    connection.set("scm:git:https://github.com/DemocracyCraft/Business.git")
                    developerConnection.set("scm:git:ssh://git@github.com/DemocracyCraft/Business.git")
                }
            }
        }
    }
}
