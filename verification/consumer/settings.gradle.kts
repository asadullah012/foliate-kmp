pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "foliate-consumer"
include(":headless", ":turnkey")

val candidateRepo = file(providers.gradleProperty("candidateRepo").get())
require(candidateRepo.isDirectory) { "Missing candidate repository: $candidateRepo" }

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    versionCatalogs {
        create("libs") { from(files("../../gradle/libs.versions.toml")) }
    }
    repositories {
        exclusiveContent {
            forRepository { maven { url = candidateRepo.toURI() } }
            filter { includeGroup("io.github.asadullah012") }
        }
        google()
        mavenCentral()
    }
}
