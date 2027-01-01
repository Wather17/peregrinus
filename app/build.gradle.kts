import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kover)
}

val releaseVersionName: String =
    (project.findProperty("versionName") as String?)?.takeIf { it.isNotBlank() } ?: "0.1.0-dev"
val rawVersionCodeProp: String? =
    (project.findProperty("versionCode") as String?)?.takeIf { it.isNotBlank() }
val releaseVersionCode: Int = if (rawVersionCodeProp == null) {
    1
} else {
    rawVersionCodeProp.toIntOrNull()?.takeIf { it > 0 }
        ?: throw GradleException("Propriedade -PversionCode inválida: '$rawVersionCodeProp' (esperado inteiro > 0).")
}

fun readSigningValue(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: (project.findProperty(propName) as String?)?.takeIf { it.isNotBlank() }

val releaseKeystorePath = readSigningValue("RELEASE_KEYSTORE_PATH", "releaseKeystorePath")
val releaseKeystorePassword = readSigningValue("RELEASE_KEYSTORE_PASSWORD", "releaseKeystorePassword")
val releaseKeyAlias = readSigningValue("RELEASE_KEY_ALIAS", "releaseKeyAlias")
val releaseKeyPassword = readSigningValue("RELEASE_KEY_PASSWORD", "releaseKeyPassword")
val releaseSigningValues = listOf(
    releaseKeystorePath,
    releaseKeystorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
)
if (releaseSigningValues.any { it != null } && releaseSigningValues.any { it == null }) {
    throw GradleException(
        "Configuração parcial de assinatura release detectada. Informe todos os 4 parâmetros " +
            "(RELEASE_KEYSTORE_PATH, RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS, RELEASE_KEY_PASSWORD) ou nenhum.",
    )
}
val hasReleaseSigning = releaseSigningValues.all { it != null }

val debugKeystorePath = readSigningValue("DEBUG_KEYSTORE_PATH", "debugKeystorePath")
val debugKeystorePassword = readSigningValue("DEBUG_KEYSTORE_PASSWORD", "debugKeystorePassword")
val debugKeyAlias = readSigningValue("DEBUG_KEY_ALIAS", "debugKeyAlias")
val debugKeyPassword = readSigningValue("DEBUG_KEY_PASSWORD", "debugKeyPassword")
val debugSigningValues = listOf(
    debugKeystorePath,
    debugKeystorePassword,
    debugKeyAlias,
    debugKeyPassword,
)
if (debugSigningValues.any { it != null } && debugSigningValues.any { it == null }) {
    throw GradleException(
        "Configuração parcial de assinatura debug de distribuição detectada. Informe todos os 4 parâmetros " +
            "(DEBUG_KEYSTORE_PATH, DEBUG_KEYSTORE_PASSWORD, DEBUG_KEY_ALIAS, DEBUG_KEY_PASSWORD) ou nenhum.",
    )
}
val hasDebugDistributionSigning = debugSigningValues.all { it != null }

android {
    namespace = "org.peregrinus.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.peregrinus.app"
        minSdk = 23
        targetSdk = 36
        versionCode = releaseVersionCode
        versionName = releaseVersionName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
        if (hasDebugDistributionSigning) {
            create("debugDistribution") {
                storeFile = file(debugKeystorePath!!)
                storePassword = debugKeystorePassword
                keyAlias = debugKeyAlias
                keyPassword = debugKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            // Stay unsigned when no distribution signing is configured to keep CI/local debug unsigned.
            signingConfig = if (hasDebugDistributionSigning) signingConfigs.getByName("debugDistribution") else null
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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
