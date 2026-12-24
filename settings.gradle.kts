// =============================================================================
// Hibernia Economy monorepo — single root Gradle build.
//
// One settings file, one wrapper, one build graph. Every JVM project is a
// subproject here; cross-project dependencies are wired with project(...) deps
// (see each build.gradle.kts), so nothing is resolved from a remote snapshot.
//
// Excluded on purpose:
//   * economy-explorer  — Node/npm + Next.js, not a JVM build.
//   * hibernia-framework, realty — git submodules, consumed as published
//     artifacts (io.paradaux:*).
// =============================================================================

// build-logic is an included build that provides the io.paradaux.*-conventions
// plugins (the shared plugin-build boilerplate). Including it under
// pluginManagement makes those plugins applyable by id, without a version, in
// any subproject's plugins { } block.
pluginManagement {
    includeBuild("build-logic")
}

// -----------------------------------------------------------------------------
// NEOFORGE PORT — build hibernia-framework from the submodule checkout (the
// PerennialWheat fork, branch neoforge) instead of resolving the published
// io.paradaux:hibernia-framework artifact from repo.paradaux.io. Substitution
// is by coordinates only, so upstream version bumps in gradle/libs.versions.toml
// merge cleanly and keep resolving the ported source.
// -----------------------------------------------------------------------------
includeBuild("hibernia-framework") {
    dependencySubstitution {
        substitute(module("io.paradaux:hibernia-framework")).using(project(":"))
    }
}

rootProject.name = "hibernia-economy"

include(":common")

// NEOFORGE PORT: the Paper test-kit (MockBukkit) is not ported yet.
// include(":test-support")

include(":treasury")
include(":treasury:treasury-api")

// NEOFORGE PORT: Business (companies, staff, firm accounts) and TreasuryAPI
// (JWT API keys, Explorer UI access, group reconciliation) are ported as mods.
include(":business")
include(":business:business-api")

include(":treasury-api-plugin")
include(":treasury-rest-api")
include(":economy-flyway")

// ChestShop: a single plugin module that shades straight to chestshop-<version>.jar. The
// old per-server-version adapter modules, the assemble module, and the former
// `:chestshop:plugin` nesting were folded into this one module when the core
// moved to a single modern (26.3) baseline.
// NEOFORGE PORT: ChestShop is replaced by an existing NeoForge shop mod, so the
// port build ignores upstream updates to this module.
// include(":chestshop")
