import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

// NEOFORGE PORT of TreasuryAPI: Java 21 mod compiled against NeoForge 21.1.x.
// Provides /treasuryapi key management, Explorer UI access and group reconciliation.
plugins {
    `java-library`
    id("net.neoforged.moddev") version "2.0.147"
    id("com.gradleup.shadow")
}

group = "io.paradaux"
version = "1.0.0-neoforge"

description = "TreasuryAPI (NeoForge port)"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    withSourcesJar()
}

repositories {
    mavenLocal()
    mavenCentral()
}

neoForge {
    version = "21.1.268"
}

dependencies {
    // Provided by the Treasury and Business mods at runtime.
    compileOnly(project(":treasury:treasury-api"))
    compileOnly(project(":business:business-api"))
    compileOnly(project(":common"))
    compileOnly(libs.hibernia.framework)
    compileOnly(libs.guice)
    compileOnly(libs.hikaricp)
    compileOnly(libs.mariadb.java.client)
    compileOnly(libs.reflections)
    compileOnly(libs.mybatis.core)
    compileOnly(libs.mybatis.guice)
    compileOnly(libs.luckperms.api)

    // Bundled: JWT signing implementation (Treasury's bundled common only derives keys).
    implementation(libs.jjwt.api)
    runtimeOnly(libs.jjwt.impl)
    runtimeOnly(libs.jjwt.jackson)

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    compileOnly(libs.jetbrains.annotations)
}

configurations.configureEach {
    resolutionStrategy {
        force("org.slf4j:slf4j-api:2.0.9")
        force("org.apache.logging.log4j:log4j-api:2.22.1")
        force("org.apache.logging.log4j:log4j-core:2.22.1")
    }
}

sourceSets {
    main {
        resources {
            exclude("plugin.yml")
        }
    }
    test {
        java.setSrcDirs(emptyList<String>())
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

val modBundle by configurations.creating {
    extendsFrom(configurations["implementation"], configurations["runtimeOnly"])
    exclude(group = "net.neoforged", module = "neoforge")
    exclude(group = "net.neoforged", module = "neoform")
    exclude(group = "net.minecraft")
}

tasks.named<ShadowJar>("shadowJar") {
    configurations = listOf(modBundle)
    archiveClassifier.set("")
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("module-info.class")
    exclude(
        "com/google/common/**",
        "com/google/errorprone/**",
        "com/google/j2objc/**",
        "com/google/thirdparty/**",
        "com/google/code/findbugs/**",
        "org/checkerframework/**",
        "javax/annotation/**",
        "org/slf4j/**",
        "org/apache/logging/**",
        "edu/umd/**",
    )
}
