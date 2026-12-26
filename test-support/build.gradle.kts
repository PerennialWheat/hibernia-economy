// Shared test harness for the economy mods. The two MockBukkit startup helpers
// stay in the upstream tree for reference and require a Paper runtime.
plugins {
    `java-library`
    id("io.paradaux.jvm-conventions")
}

description = "Hibernia shared test-kit (database, API contracts and message-key assertions)"

repositories { mavenCentral() }

sourceSets.main {
    java.exclude("**/HiberniaStartupAssertion.java", "**/StartupLifecycle.java")
}

dependencies {
    api(libs.hibernia.framework)
    api(libs.guice)
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
    api(libs.assertj.core)
    api(libs.mockito.junit.jupiter)
    api(libs.archunit)
    api(libs.jqwik)
    runtimeOnly(libs.junit.platform.launcher)

    // Shared MariaDB integration-test harness (io.paradaux.hibernia.testsupport.db).
    // compileOnly, not api: chestshop consumes this kit for its startup test only and
    // shouldn't inherit a database stack. The DB-backed consumers (treasury, business,
    // treasury-api-plugin) already declare these at test scope.
    compileOnly(libs.mariadb4j)
    implementation(project(":common"))
    compileOnly(libs.hikaricp)
    compileOnly(libs.flyway.core)
    // The implementing module supplies its Treasury API at test scope.
    compileOnly(project(":treasury:treasury-api"))
}

// Stage ops/money-invariants.sql into the jar so LedgerInvariants runs the exact
// check operators run against production — one source of truth, no copy to drift
// (same approach as the economy-flyway migrations staged onto each module's tests).
tasks.named<ProcessResources>("processResources") {
    from(rootProject.file("ops/money-invariants.sql")) {
        into("io/paradaux/hibernia/testsupport/db")
    }
}

// Unit tests for the harness's own guards (db.DisposableDatabase).
dependencies {
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
