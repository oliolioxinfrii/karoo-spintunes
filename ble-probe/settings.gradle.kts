pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        mavenLocal {
            content { includeGroup("io.hammerhead") }
        }
        maven {
            url = uri("https://maven.pkg.github.com/hammerheadnav/karoo-ext")
            content { includeGroup("io.hammerhead") }
            credentials {
                username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GPR_USER")).orNull
                password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GPR_KEY")).orNull
            }
        }
    }
}
rootProject.name = "ble-probe"
