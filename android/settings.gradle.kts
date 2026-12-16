import org.gradle.api.initialization.resolve.RepositoriesMode
import java.net.URI

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // Maven Central again, when it is away
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // Maven Central again, when it is away
        maven { url = URI("https://www.jitpack.io") } // MPAndroidChart
    }
}
rootProject.name = "CoMaps"
include(":app")
include(":sdk")
include(":jndcrash")
project(":jndcrash").projectDir = file("../3party/jndcrash")
