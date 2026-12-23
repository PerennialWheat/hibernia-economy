import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

// NEOFORGE PORT of Treasury: Java 21 mod compiled against NeoForge 21.1.x.
// Paper-only files (Vault, PlaceholderAPI, Tasklie, ChestShop market impl,
// sales command, and the Vault calling-plugin detector) remain in the tree but
// are excluded from the NeoForge compilation until they get their own port.
plugins {
    `java-library`
    id("net.neoforged.moddev") version "2.0.147"
    id("com.gradleup.shadow")
}

group = "io.paradaux"
version = "1.0.0-neoforge"

description = "Treasury (NeoForge port)"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    withSourcesJar()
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
    implementation(project(":treasury:treasury-api"))
    implementation(project(":common"))
    implementation(project(":economy-flyway"))
    implementation(libs.hibernia.framework)

    implementation(libs.flyway.core)
    implementation(libs.flyway.mysql)
    implementation(libs.hikaricp)
    implementation(libs.mariadb.java.client)
    implementation(libs.reflections)
    implementation(libs.mybatis.core)
    implementation(libs.mybatis.guice)
    implementation(libs.guice)

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    compileOnly(libs.jetbrains.annotations)
    // Optional runtime soft-dependency: the LuckPerms NeoForge mod provides the API.
    compileOnly(libs.luckperms.api)
    // Elements: Vault API (separate mod installed alongside Treasury). Published to Maven Local.
    compileOnly("com.tac5studios:elements_vault:1.0.2")
    // Optional soft dependencies for the WorldGuard region companion.
    compileOnly("curse.maven:worldguard-neoforge-1706897:8944941")
    compileOnly("curse.maven:worldedit-225608:5830452")
}

// ModDev pins the Minecraft 1.21.1 dependency set (slf4j/log4j etc.) strictly on
// the compile classpath. Align transitive asks from the server libraries with those
// versions so the one shared runtime classpath resolves cleanly.
configurations.configureEach {
    resolutionStrategy {
        force("org.slf4j:slf4j-api:2.0.9")
        force("org.apache.logging.log4j:log4j-api:2.22.1")
        force("org.apache.logging.log4j:log4j-core:2.22.1")
    }
}

// Flyway cannot scan NeoForge's "union:" classloader URLs; bundle a plain list of
// migration file names so SchemaMigrator can extract them to a temp filesystem dir.
val migrationSourceDir = rootProject.file("economy-flyway/src/main/resources/db/migration")
val generatedMigrationIndexDir = layout.buildDirectory.dir("generated/migration-index")
val generateMigrationIndex by tasks.registering {
    inputs.dir(migrationSourceDir)
    outputs.dir(generatedMigrationIndexDir)
    doLast {
        val out = generatedMigrationIndexDir.get().asFile.resolve("db/migration")
        out.mkdirs()
        val names = migrationSourceDir.listFiles { file -> file.isFile && file.name.endsWith(".sql") }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
        out.resolve("index.txt").writeText(names.joinToString("\n"))
    }
}

sourceSets {
    main {
        resources.srcDir(generateMigrationIndex)
        java {
            exclude(
                "io/paradaux/treasury/adapters/**",
                "io/paradaux/treasury/integration/TreasuryPlaceholderExpansion.java",
                "io/paradaux/treasury/integration/TreasuryPlaceholderHook.java",
                "io/paradaux/treasury/deployment/**",
                "io/paradaux/treasury/guice/VaultModule.java",
                "io/paradaux/treasury/internal/utils/CallingPluginDetector.java",
            )
        }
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

tasks.named<ProcessResources>("processResources") {
    dependsOn(generateMigrationIndex)
}

// Bundle only the mod's third-party runtime libraries — never the NeoForge/Minecraft
// platform jars that ModDev puts on runtimeClasspath (the server provides those).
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
    // WorldGuard's JarJar ships snakeyaml 2.0 + flyway-core 3.0 as separate modules in
    // the NeoForge module layer; relocate ours so both mods can coexist without
    // split-package collisions.
    relocate("org.yaml.snakeyaml", "io.paradaux.treasury.shaded.snakeyaml")
    relocate("org.flywaydb", "io.paradaux.treasury.shaded.flyway")
    // These libraries are already modules on the NeoForge server module layer;
    // shading copies into the mod jar would create Java split-package conflicts.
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
