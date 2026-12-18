import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.jetbrains.compose)
}

kotlin {
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    android {
        namespace = "com.saltnote.compose"
        compileSdk = 37
        minSdk = 29
        androidResources {
            enable = true
        }
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":app:nativeBridge"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)
            implementation(compose.ui)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.latex.renderer)
            implementation(libs.latex.fonts.katex)
            implementation(libs.zxing.core)
        }

        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.pdfbox)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }

        val desktopTest by getting {
            dependencies {
                implementation(libs.junit.jupiter)
                implementation("org.jetbrains.compose.ui:ui-test:${libs.versions.composeMultiplatform.get()}")
                runtimeOnly(libs.junit.platform.launcher)
            }
        }

        val androidMain by getting {
            dependencies {
                implementation(libs.kotlinx.coroutines.android)
                implementation(libs.androidx.activity.compose)
                implementation(libs.androidx.core.ktx)
                implementation(libs.androidx.input.motionprediction)
                implementation(libs.androidx.camera.core)
                implementation(libs.androidx.camera.camera2)
                implementation(libs.androidx.camera.lifecycle)
                implementation(libs.androidx.camera.view)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.saltnote.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "SaltNote"
            // Installer platforms (MSI/DMG/DEB) require strict numeric MAJOR.MINOR.PATCH;
            // pre-release display version (1.0.0-rc.1) is exposed via SALTNOTE_VERSION_NAME.
            packageVersion = "1.0.0"
            description = "Local-First Study System & Dual-Mode Notebook with Study Plan, Salt Exam, FSRS, and Encrypted Backups"
            vendor = "SaltNote Contributors"

            windows {
                iconFile.set(project.file("src/desktopMain/resources/saltnote-icon.ico"))
            }
            linux {
                iconFile.set(project.file("src/desktopMain/resources/saltnote-icon.png"))
            }
        }
    }
}

// Forward MVP documentation convenience tasks (`:app:composeApp:assembleDebug` / `installDebug`)
val runReviewRegressions = providers.gradleProperty("saltnoteReviewRegressions").isPresent

tasks.withType<Test>().configureEach {
    useJUnitPlatform {
        if (runReviewRegressions) {
            includeTags("review-regression")
        } else {
            excludeTags("review-regression")
        }
    }
}

tasks.register("assembleDebug") {
    group = "saltnote"
    description = "Assemble Android Debug APK via :app:androidApp:assembleDebug"
    dependsOn(":app:androidApp:assembleDebug")
}

tasks.register("installDebug") {
    group = "saltnote"
    description = "Install Android Debug APK onto connected device via :app:androidApp:installDebug"
    dependsOn(":app:androidApp:installDebug")
}
