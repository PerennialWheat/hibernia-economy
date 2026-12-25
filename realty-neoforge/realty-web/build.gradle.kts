import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

// NeoForge companion build for Realty's web explorer: the upstream realty-rest API +
// realty-explorer front end, built as one realty-web-dist jar against the backend classes
// already copied into realty-neoforge. The mod's QueryService supplies live WorldGuard
// geometry and names exactly as the Paper query-service adapter does.

plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}

group = "io.github.md5sha256"
version = "2.7.1-neoforge"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

repositories {
    mavenCentral()
}

sourceSets {
    main {
        java {
            // Reuse the platform-neutral backend already ported into realty-neoforge.
            srcDir("../src/main/java")
            include("io/github/md5sha256/realty/rest/**")
            include("io/github/md5sha256/realty/dist/**")
            include("io/github/md5sha256/realty/api/**")
            include("io/github/md5sha256/realty/database/**")
            include("io/github/md5sha256/realty/fees/SaleFeeResolver.java")
            include("io/github/md5sha256/realty/fees/FeeCalculator.java")
            include("io/github/md5sha256/realty/DatabaseSettings.java")
        }
        resources {
            srcDir(layout.buildDirectory.dir("generated-resources"))
        }
    }
}

dependencies {
    implementation("org.mybatis:mybatis:3.6.0")
    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.6")
    implementation("org.spongepowered:configurate-yaml:4.2.0")
    implementation("org.jetbrains:annotations:26.0.2-1")
    implementation("io.javalin:javalin:7.2.3")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.18.2")
    implementation("org.slf4j:slf4j-simple:2.0.16")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(21)
}

// Build the explorer with Node and bundle its dist/ as /web inside the jar.
val copyExplorer by tasks.registering(Copy::class) {
    dependsOn(":explorer:npmBuild")
    from(project(":explorer").layout.projectDirectory.dir("dist"))
    into(layout.buildDirectory.dir("generated-resources/web"))
}

tasks.named("processResources") {
    dependsOn(copyExplorer)
}

tasks.named<ShadowJar>("shadowJar") {
    archiveBaseName.set("realty-web-dist")
    archiveClassifier.set("all")
    manifest {
        attributes["Main-Class"] = "io.github.md5sha256.realty.dist.RealtyWebDistMain"
    }
    mergeServiceFiles()
}

// Only the bundled dist jar is needed.
tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named("build") {
    dependsOn(tasks.named("shadowJar"))
}
