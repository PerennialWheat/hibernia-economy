import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

// NeoForge port of Realty: platform-neutral backend (MyBatis + MariaDB + Configurate)
// plus a NeoForge command/WorldGuard/Treasury glue layer. Java 21 only (the server runs 21).
plugins {
    `java-library`
    id("net.neoforged.moddev") version "2.0.147"
    id("com.gradleup.shadow") version "9.6.1"
}

group = "io.github.md5sha256"
version = "1.0.0-neoforge"

description = "Realty (NeoForge port)"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

repositories {
    mavenLocal()
    mavenCentral()
    maven { url = uri("https://cursemaven.com") }
}

neoForge {
    version = "21.1.268"
}

dependencies {
    // Backend libraries. Bundled and relocated in the shadow jar so they cannot collide with
    // Treasury's or WorldGuard's bundled copies on the NeoForge module layer.
    implementation("org.mybatis:mybatis:3.6.0")
    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.6")
    implementation("org.spongepowered:configurate-yaml:4.2.0")
    implementation("org.jetbrains:annotations:26.0.2-1")

    // MiniMessage/Adventure text for messages.yml, sign lines and region profiles. Relocated in the
    // shadow jar so it cannot collide with the Adventure bundled by Treasury/Business/framework.
    implementation("net.kyori:adventure-api:4.26.1")
    implementation("net.kyori:adventure-text-minimessage:4.26.1")
    implementation("net.kyori:adventure-text-serializer-gson:4.26.1")
    implementation("net.kyori:adventure-text-serializer-plain:4.26.1")

    // Provided at runtime by the WorldGuard / WorldEdit mods (optional soft dependencies).
    compileOnly("curse.maven:worldguard-neoforge-1706897:8944941")
    compileOnly("curse.maven:worldedit-225608:5830452")

    // Provided at runtime by the Treasury (required) and Business (optional) mods. The jars are
    // snapshots of the monorepo's :treasury:treasury-api and :business:business-api outputs.
    compileOnly(files("libs/treasury-api-3.0.0-SNAPSHOT.jar"))
    compileOnly(files("libs/business-api-4.0.0-SNAPSHOT.jar"))
    // NeoForge bus events posted by Treasury (TaxCycleBusEvent).
    compileOnly(files("../treasury/build/libs/treasury-1.0.0-neoforge.jar"))
    // Optional runtime soft-dependency: the LuckPerms NeoForge mod provides the API.
    compileOnly("net.luckperms:api:5.4")
}

configurations.configureEach {
    resolutionStrategy {
        force("org.slf4j:slf4j-api:2.0.9")
        force("org.apache.logging.log4j:log4j-api:2.22.1")
        force("org.apache.logging.log4j:log4j-core:2.22.1")
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(21)
}

// Bundle only the mod's third-party runtime libraries - never the NeoForge/Minecraft platform jars.
val modBundle by configurations.creating {
    extendsFrom(configurations["implementation"], configurations["runtimeOnly"])
    exclude(group = "net.neoforged", module = "neoforge")
    exclude(group = "net.neoforged", module = "neoform")
    exclude(group = "net.minecraft")
}

tasks.named<ShadowJar>("shadowJar") {
    configurations = listOf(modBundle)
    archiveClassifier.set("")
    archiveBaseName.set("realty")
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("module-info.class")

    val base = "io.github.md5sha256.realty.shaded"
    relocate("org.apache.ibatis", "$base.org.apache.ibatis")
    relocate("org.mybatis", "$base.org.mybatis")
    relocate("org.mariadb", "$base.org.mariadb")
    relocate("org.spongepowered", "$base.org.spongepowered")
    relocate("org.yaml.snakeyaml", "$base.org.yaml.snakeyaml")
    relocate("io.leangen.geantyref", "$base.io.leangen.geantyref")
    relocate("org.jetbrains.annotations", "$base.org.jetbrains.annotations")
    relocate("org.intellij.lang", "$base.org.intellij.lang")
    relocate("com.fasterxml.jackson", "$base.com.fasterxml.jackson")
    relocate("net.kyori", "$base.net.kyori")

    // Libraries already on the NeoForge server module layer; shading copies would create split
    // packages.
    exclude(
        "com/google/common/**",
        "com/google/gson/**",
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

// The plain (unshaded) jar would collide with the shadow jar's file name; ship only the shadow jar.
tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named("build") {
    dependsOn(tasks.named("shadowJar"))
}
