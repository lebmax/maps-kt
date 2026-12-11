import org.gradle.api.tasks.bundling.Zip
import space.kscience.gradle.useApache2Licence
import space.kscience.gradle.useSPCTeam

plugins {
    id("space.kscience.gradle.project")
}

allprojects {
    group = "space.kscience"
    version = "0.4.0-dev-8"

    plugins.withId("dev.opensavvy.resources.producer") {
        tasks.withType<Zip>().matching { it.name.endsWith("ResourceArchive") }.configureEach {
            // Exclude a stable input at copy time so empty resource sets still produce a ZIP.
            from(rootProject.buildFile) {
                eachFile { exclude() }
            }
        }
    }
}

ksciencePublish {
    pom("https://github.com/SciProgCentre/controls-kt") {
        useApache2Licence()
        useSPCTeam()
    }
    repository("spc","https://maven.sciprog.center/kscience")
    central()
}

readme.readmeTemplate = file("docs/templates/README-TEMPLATE.md")


