import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kover)
}

android {
    namespace = "org.peregrinus.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.peregrinus.app"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        getByName("debug") {
            // Keep the CI artifact unsigned and avoid creating a debug keystore.
            signingConfig = null
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

kover {
    reports {
        filters {
            excludes {
                androidGeneratedClasses()
                annotatedBy("androidx.compose.runtime.Composable")
                classes(
                    "org.peregrinus.app.MainActivity",
                    "org.peregrinus.app.PeregrinusContainer",
                    "org.peregrinus.app.PeregrinusContainer\$*",
                    "*ComposableSingletons*",
                    "*_Impl",
                    "*_Impl\$*",
                )
            }
        }

        verify {
            rule {
                minBound(85)
            }
        }
    }
}

val verifyCoreDataCoverageDebug = tasks.register<Exec>("verifyCoreDataCoverageDebug") {
    dependsOn("koverXmlReportDebug")
    commandLine(
        "python3",
        "-B",
        rootProject.file("scripts/verify_kover_core_data.py").absolutePath,
        layout.buildDirectory.file("reports/kover/reportDebug.xml").get().asFile.absolutePath,
    )
}

tasks.register<Exec>("testKoverCoreDataVerifier") {
    workingDir(rootProject.projectDir)
    commandLine(
        "python3",
        "-B",
        "-m",
        "unittest",
        "discover",
        "-s",
        "scripts",
        "-p",
        "test_verify_kover_core_data.py",
    )
}

verifyCoreDataCoverageDebug.configure {
    dependsOn("testKoverCoreDataVerifier")
}

tasks.matching { it.name == "koverVerifyDebug" }.configureEach {
    dependsOn(verifyCoreDataCoverageDebug)
}
