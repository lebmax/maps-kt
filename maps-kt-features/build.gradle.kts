plugins {
    id("space.kscience.gradle.mpp")
    alias(spclibs.plugins.compose.compiler)
    alias(spclibs.plugins.compose.jb)
    `maven-publish`
}

val kmathVersion: String by rootProject.extra
val measureFeatures = providers.environmentVariable("MAPS_FEATURE_BENCHMARK").orNull == "1"

kscience {
    jvm()
//    js()
    wasmJs { browser() }

    useCoroutines()

    useSerialization {
        json()
    }

    useSerialization(sourceSet = space.kscience.gradle.DependencySourceSet.TEST) {
        protobuf()
    }

    commonMain{
        api(projects.trajectoryKt)
        api(compose.runtime)
        api(compose.foundation)
        api(compose.material)
        api(compose.ui)

        api(libs.attributes.serialization)
        api("io.github.oshai:kotlin-logging:7.0.7")
    }

    jvmMain{
        api("org.jfree:org.jfree.svg:5.0.6")
    }
    jvmTest {
        implementation(compose.desktop.currentOs)
        implementation(spclibs.logback.classic)
    }
}

if (measureFeatures) {
    kotlin.sourceSets {
        named("commonTest") {
            kotlin.srcDir("src/benchmarks/kotlin")
            dependencies { implementation(projects.mapsKtCompose) }
        }
        named("jvmTest") { kotlin.srcDir("src/benchmarks/jvm") }
        named("wasmJsTest") { kotlin.srcDir("src/benchmarks/wasm") }
    }
}
