import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

// NEOFORGE PORT of Business: Java 21 mod compiled against NeoForge 21.1.x.
// Paper-only glue (CarbonChat channel, PlaceholderAPI expansion, Curator/Usher
// dialogs) is replaced with NeoForge equivalents or excluded from the port build.
plugins {
    `java-library`
    id("net.neoforged.moddev") version "2.0.147"
    id("io.paradaux.neoforge-server-conventions")
}

group = "io.paradaux"

description = "Business (NeoForge port)"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    withSourcesJar()
}

repositories {
    mavenCentral()
}

neoForge {
    version = "21.1.268"
    addModdingDependenciesTo(sourceSets.test.get())
}

dependencies {
    testImplementation(testFixtures(project(":treasury")))
    testImplementation(project(":treasury:treasury-api"))
    testImplementation(project(":common"))

    // Bundled: the public Business API snapshots.
    implementation(project(":business:business-api"))

    // Provided at runtime by the Treasury mod (required dependency) and its bundled
    // framework/common/Guice/MyBatis stack. Keeping these compileOnly avoids duplicate
    // classes across NeoForge mod modules.
    compileOnly(project(":treasury:treasury-api"))
    // NeoForge bus wrappers (TaxCycleBusEvent, ChestShopSaleBusEvent) live in Treasury.
    compileOnly(project(":treasury"))
    compileOnly(project(":common"))
    compileOnly(libs.hibernia.framework)
    compileOnly(libs.guice)
    compileOnly(libs.hikaricp)
    compileOnly(libs.mariadb.java.client)
    compileOnly(libs.reflections)
    compileOnly(libs.mybatis.core)
    compileOnly(libs.mybatis.guice)

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    compileOnly(libs.jetbrains.annotations)
    // Optional runtime soft-dependency: the LuckPerms NeoForge mod provides the API.
    compileOnly(libs.luckperms.api)
}

sourceSets {
    main {
        java {
            exclude(
                // CarbonChat is a Paper-only chat plugin; firm chat is handled by the
                // NeoForge ServerChatEvent implementation in FirmChatServiceImpl.
                "io/paradaux/business/chat/CarbonFirmChat.java",
                "io/paradaux/business/chat/FirmChatChannel.java",
                // PlaceholderAPI is Paper-only; the cache logic lives in the API/commands.
                "io/paradaux/business/integration/BusinessPlaceholderExpansion.java",
                "io/paradaux/business/integration/BusinessPlaceholderHook.java",
                // Curator/Usher are Paper-only in the framework; Business ships a
                // NeoForge chest-menu implementation instead.
                "io/paradaux/business/dialogs/**",
            )
        }
        resources {
            exclude("plugin.yml")
        }
    }
    test {
        // Preserve Paper fixtures upstream. New tests compile by default.
        java.exclude(
            "io/paradaux/business/commands/CommandActorTest.java",
            "io/paradaux/business/commands/SalesCommandsBoundsTest.java",
            "io/paradaux/business/commands/FirmInfoCommandTest.java",
            "io/paradaux/business/chat/FirmChatServiceTest.java",
            "io/paradaux/business/chat/FirmChatWithoutCarbonTest.java",
            "io/paradaux/business/commands/AccountTransferCommandTest.java",
            "io/paradaux/business/commands/DirectDebitCommandsTest.java",
            "io/paradaux/business/commands/FinanceCommandGateTest.java",
            "io/paradaux/business/commands/FirmGateTest.java",
            "io/paradaux/business/commands/FirmMemoTest.java",
            "io/paradaux/business/commands/FirmReleaseNameCommandTest.java",
            "io/paradaux/business/commands/MenuCommandsTest.java",
            "io/paradaux/business/commands/PublicDepositCommandTest.java",
            "io/paradaux/business/commands/ReloadCommandTest.java",
            "io/paradaux/business/commands/ShopAliasCommandTest.java",
            "io/paradaux/business/dialogs/FirmDashboardTest.java",
            "io/paradaux/business/dialogs/FirmMenuTest.java",
            "io/paradaux/business/dialogs/WrappedDialogTest.java",
            "io/paradaux/business/integration/BusinessPlaceholderExpansionTest.java",
            "io/paradaux/business/integration/BusinessPlaceholderHookTest.java",
            "io/paradaux/business/integration/BusinessWithoutPlaceholderApiTest.java",
            "io/paradaux/business/internal/api/BusinessApiImplTest.java",
            "io/paradaux/business/internal/model/config/BalanceTaxConfigurationBukkitCtorTest.java",
            "io/paradaux/business/internal/model/config/BalanceTaxConfigurationTest.java",
            "io/paradaux/business/internal/model/config/BalanceTaxConfigurationYamlTest.java",
            "io/paradaux/business/internal/model/config/FirmConfigurationTest.java",
            "io/paradaux/business/services/impl/FirmNotificationServiceImplTest.java",
            "io/paradaux/business/services/impl/FirmPlayerServiceImplTest.java",
            "io/paradaux/business/services/impl/FirmServiceImplTest.java",
            "io/paradaux/business/startup/BusinessStartupTest.java",
            "io/paradaux/business/threading/BusinessMessagesTest.java",
            "io/paradaux/business/threading/MainThreadAccessTest.java",
        )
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
