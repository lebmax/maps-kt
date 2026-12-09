@file:OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)

plugins {
    kotlin("multiplatform")
    alias(spclibs.plugins.compose.compiler)
    alias(spclibs.plugins.compose.jb)
}

kotlin {
    jvm()
    wasmJs {
        browser()
        binaries.executable()
    }
    sourceSets {
        commonMain.dependencies {
            implementation(projects.demo.composeModelData)
            implementation(projects.mapsKtCompose)
            implementation(compose.material)
            implementation(compose.materialIconsExtended)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(spclibs.kotlinx.coroutines.test)
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
        }
    }
}

compose.desktop {
    application {
        mainClass = "space.kscience.maps.demo.composition.MainKt"
    }
}

compose.web {}

tasks.named<Test>("jvmTest") {
    inputs.property("pointerSmokeEnabled", providers.environmentVariable("MAPS_POINTER_TEST").orElse("0"))
}

tasks.register<JavaExec>("measureModelBridge") {
    group = "verification"
    description = "Measure the prototype adapter, excluding Compose rendering and model updates."
    dependsOn("jvmMainClasses")
    classpath(kotlin.targets["jvm"].compilations["main"].output.allOutputs, configurations["jvmRuntimeClasspath"])
    mainClass = "space.kscience.maps.demo.composition.FleetMeasurementsKt"
    args(layout.buildDirectory.file("research/measurements.json").get().asFile.absolutePath)
}
