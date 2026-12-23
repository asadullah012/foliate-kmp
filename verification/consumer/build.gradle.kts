import com.android.build.api.dsl.ApplicationExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.compose.compiler) apply false
}

val catalog = libs
val readerVersion = providers.gradleProperty("readerVersion").get()
val shared = file("shared")

subprojects {
    apply(plugin = "com.android.application")
    apply(plugin = "org.jetbrains.kotlin.multiplatform")
    apply(plugin = "org.jetbrains.compose")
    apply(plugin = "org.jetbrains.kotlin.plugin.compose")

    val artifact = if (name == "headless") "foliate-kmp-core" else "foliate-kmp-compose"
    extensions.configure<KotlinMultiplatformExtension> {
        androidTarget()
        iosSimulatorArm64().binaries.framework {
            baseName = "ReaderConsumer"
            isStatic = true
        }
        sourceSets {
            commonMain.dependencies {
                implementation("io.github.asadullah012:$artifact:$readerVersion")
            }
            androidMain {
                kotlin.srcDir(shared.resolve("androidMain/kotlin"))
                dependencies { implementation(catalog.androidx.activity.compose) }
            }
            iosSimulatorArm64Main { kotlin.srcDir(shared.resolve("iosMain/kotlin")) }
        }
    }
    extensions.configure<ApplicationExtension> {
        namespace = "io.github.asadullah012.consumer.${project.name}"
        compileSdk = catalog.versions.android.compileSdk.get().toInt()
        defaultConfig {
            minSdk = catalog.versions.android.minSdk.get().toInt()
            targetSdk = catalog.versions.android.targetSdk.get().toInt()
            versionCode = 1
            versionName = readerVersion
        }
        sourceSets.getByName("main") {
            manifest.srcFile(shared.resolve("androidMain/AndroidManifest.xml"))
            assets.srcDir(rootProject.file("../../sample/src/commonMain/composeResources/files"))
        }
        buildTypes.getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Local verification APKs are installable without a production key.
            signingConfig = signingConfigs.getByName("debug")
        }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_21
            targetCompatibility = JavaVersion.VERSION_21
        }
    }
}
