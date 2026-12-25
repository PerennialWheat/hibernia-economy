import com.github.gradle.node.npm.task.NpmTask

plugins {
    base
    id("com.github.node-gradle.node") version "7.1.0"
}

node {
    // Pinned to the same Node as upstream Realty's explorer build.
    version.set("22.18.0")
    download.set(true)
}

val npmBuild by tasks.registering(NpmTask::class) {
    dependsOn(tasks.named("npmInstall"))
    npmCommand.set(listOf("run", "build"))
    inputs.dir("src")
    inputs.file("index.html")
    inputs.file("package.json")
    inputs.file("tsconfig.json")
    inputs.file("vite.config.ts")
    inputs.file("../src/main/resources/openapi.yaml")
    outputs.dir(layout.projectDirectory.dir("dist"))
}

val npmTest by tasks.registering(NpmTask::class) {
    dependsOn(tasks.named("npmInstall"))
    npmCommand.set(listOf("run", "test"))
    inputs.dir("src")
    inputs.file("package.json")
    outputs.upToDateWhen { false }
}

tasks.named("assemble") {
    dependsOn(npmBuild)
}

tasks.named("check") {
    dependsOn(npmTest)
}
