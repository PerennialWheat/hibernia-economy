import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import java.util.Properties

// NEOFORGE PORT of Treasury: Java 21 mod compiled against NeoForge 21.1.x.
// Keep incompatible Paper adapters in the tree for upstream merges.
plugins {
    `java-library`
    `java-test-fixtures`
    id("net.neoforged.moddev") version "2.0.147"
    id("io.paradaux.neoforge-server-conventions")
}

group = "io.paradaux"

description = "Treasury (NeoForge port)"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    withSourcesJar()
}

repositories {
    mavenCentral()
    maven { url = uri("https://cursemaven.com") }
}

neoForge {
    version = "21.1.268"
    addModdingDependenciesTo(sourceSets.test.get())
}

// Vault uses NeoGradle 8, so build its 1.21.1 artifact with its own wrapper.
// The wrapper checks its own inputs on every invocation, even at an unchanged version.
val vaultDir = rootProject.file(providers.gradleProperty("hibernia.vaultDir").getOrElse("../Elements-Vault"))
val vaultProperties = Properties().apply {
    vaultDir.resolve("gradle.properties").inputStream().use { load(it) }
}
val vaultJar = vaultDir.resolve(
    "build/libs/${vaultProperties.getProperty("mod_id")}-${vaultProperties.getProperty("mod_version")}.jar",
)
val buildVault by tasks.registering(Exec::class) {
    workingDir(vaultDir)
    environment("JAVA_HOME", javaToolchains.launcherFor(java.toolchain).get().metadata.installationPath.asFile)
    val wrapper = if (System.getProperty("os.name").startsWith("Windows")) {
        listOf("cmd", "/c", "gradlew.bat")
    } else {
        listOf("sh", "gradlew")
    }
    commandLine(wrapper + ":jar")
}

dependencies {
    testFixturesImplementation(project(":treasury:treasury-api"))
    testFixturesImplementation(project(":common"))
    testFixturesImplementation(libs.guice)
    testFixturesImplementation(libs.hibernia.framework)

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
    compileOnly(files(vaultJar).builtBy(buildVault))
    testImplementation(files(vaultJar).builtBy(buildVault))
    // Optional soft dependencies for the WorldGuard region companion.
    compileOnly("curse.maven:worldguard-neoforge-1706897:8944941")
    compileOnly("curse.maven:worldedit-225608:5830452")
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
                "io/paradaux/treasury/dialogs/WrappedDialog.java",
                "io/paradaux/treasury/integration/TreasuryPlaceholderExpansion.java",
                "io/paradaux/treasury/integration/TreasuryPlaceholderHook.java",
                "io/paradaux/treasury/guice/VaultModule.java",
                "io/paradaux/treasury/internal/utils/CallingPluginDetector.java",
            )
        }
        resources {
            exclude("plugin.yml")
        }
    }
    test {
        // Preserve Paper fixtures upstream. New tests compile by default.
        java.exclude(
            "io/paradaux/treasury/events/FirstPlayerJoinEventTest.java",
            "io/paradaux/treasury/tasks/SalaryTaskTest.java",
            "io/paradaux/treasury/adapters/VaultEconomyAdapterTest.java",
            "io/paradaux/treasury/dialogs/WrappedDialogTest.java",
            "io/paradaux/treasury/commands/BalanceCommandTest.java",
            "io/paradaux/treasury/commands/FineCommandAuthorizationTest.java",
            "io/paradaux/treasury/commands/FineCommandTest.java",
            "io/paradaux/treasury/commands/GovCommandTest.java",
            "io/paradaux/treasury/commands/PayCommandTest.java",
            "io/paradaux/treasury/commands/SalesCommandTest.java",
            "io/paradaux/treasury/commands/TransactionEntryRendererTest.java",
            "io/paradaux/treasury/commands/TransactionsCommandTest.java",
            "io/paradaux/treasury/commands/TreasuryCommandAsyncTest.java",
            "io/paradaux/treasury/deployment/TasklieDeploymentListenerTest.java",
            "io/paradaux/treasury/flags/FeatureFlagProviderTest.java",
            "io/paradaux/treasury/integration/TreasuryPlaceholderExpansionTest.java",
            "io/paradaux/treasury/integration/TreasuryPlaceholderHookTest.java",
            "io/paradaux/treasury/integration/TreasuryWithoutPlaceholderApiTest.java",
            "io/paradaux/treasury/internal/model/config/AtomicConfigurationReloadTest.java",
            "io/paradaux/treasury/internal/model/config/BalanceTaxConfigurationBukkitCtorTest.java",
            "io/paradaux/treasury/internal/model/config/BalanceTaxConfigurationYamlTest.java",
            "io/paradaux/treasury/internal/model/config/SalaryConfigurationTest.java",
            "io/paradaux/treasury/internal/model/config/SourceIncomeTaxConfigurationBukkitCtorTest.java",
            "io/paradaux/treasury/services/impl/ConfigReloadServiceImplTest.java",
            "io/paradaux/treasury/services/impl/SalaryServiceImplTest.java",
            "io/paradaux/treasury/startup/TreasuryStartupFailureTest.java",
            "io/paradaux/treasury/startup/TreasuryStartupTest.java",
            "io/paradaux/treasury/tasks/AccountResolutionAuditTaskTest.java",
        )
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

// Exercise the shipped, relocated Flyway provider in an isolated class loader.
tasks.test {
    val artifact = tasks.named<ShadowJar>("shadowJar").flatMap { it.archiveFile }
    inputs.file(artifact)
    systemProperty("treasury.pluginJar", artifact.get().asFile.absolutePath)
}
