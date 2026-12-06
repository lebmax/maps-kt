plugins {
    id("space.kscience.gradle.mpp")
}

kscience {
    jvm()
    wasmJs { browser() }
    useCoroutines()
}
