import java.io.StringReader
import java.util.Properties
import org.gradle.api.GradleException

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Credenciales de firma release: nunca se leen de archivos versionados.
// Prioridad: keystore.properties local > variables de entorno JEXPLAYER_*.
val keystorePropertiesFile = rootProject.layout.projectDirectory.file("keystore.properties")
val keystoreProperties: Properties = providers.fileContents(keystorePropertiesFile).asText
    .map { contenido -> Properties().apply { load(StringReader(contenido)) } }
    .getOrElse(Properties())

val signingValue: (String, String) -> String? = { propiedad, variableEntorno ->
    keystoreProperties.getProperty(propiedad)?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable(variableEntorno).orNull?.takeIf { it.isNotBlank() }
}

val releaseStoreFilePath = signingValue("storeFile", "JEXPLAYER_KEYSTORE_FILE")
val releaseStoreFile = releaseStoreFilePath?.let { rootProject.file(it.trim()) }
val releaseStorePassword = signingValue("storePassword", "JEXPLAYER_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "JEXPLAYER_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "JEXPLAYER_KEY_PASSWORD")

// Mensaje sin credenciales ni rutas: solo indica qué falta.
val releaseSigningProblem: String? = when {
    releaseStoreFilePath == null ->
        "falta storeFile (keystore.properties) o JEXPLAYER_KEYSTORE_FILE"
    releaseStoreFile == null || !releaseStoreFile.isFile ->
        "el keystore configurado no existe o no es un archivo"
    releaseStorePassword == null -> "falta storePassword o JEXPLAYER_KEYSTORE_PASSWORD"
    releaseKeyAlias == null -> "falta keyAlias o JEXPLAYER_KEY_ALIAS"
    releaseKeyPassword == null -> "falta keyPassword o JEXPLAYER_KEY_PASSWORD"
    else -> null
}
val hasReleaseSigning = releaseSigningProblem == null

android {
    namespace = "com.cloudjex.jexplayer"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.cloudjex.jexplayer"
        minSdk = 24
        targetSdk = 37
        versionCode = 5
        versionName = "0.1.0-beta.5"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlinx.**")
            }
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("/META-INF/*")
    }
}

// No se permite producir un release sin firma: falla con un mensaje claro y sin
// exponer credenciales. Debug y benchmark no pasan por esta comprobación.
if (releaseSigningProblem != null) {
    val message = "No se puede generar un release firmado: $releaseSigningProblem. " +
        "Crea keystore.properties (ignorado por Git) o define las variables JEXPLAYER_*."
    val releaseSigningTasks = setOf(
        "assembleRelease",
        "bundleRelease",
        "packageRelease",
        "packageReleaseBundle",
        "signReleaseBundle",
        "installRelease"
    )
    tasks.configureEach {
        if (name in releaseSigningTasks) {
            doFirst { throw GradleException(message) }
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.coil.compose)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.jaudiotagger)
    implementation(libs.androidx.datastore.preferences)
}
