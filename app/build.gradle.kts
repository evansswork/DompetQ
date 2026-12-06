import java.io.File
import java.util.UUID

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.gms.google.services)
}

// The previous week's local mode is also available without a Firebase project.
if (file("google-services.json").isFile) {
    apply(plugin = "com.google.gms.google-services")
}

val appDirectory = layout.projectDirectory.asFile.canonicalFile
val userDirectory = File(System.getProperty("user.home"))
val documentsDirectory = userDirectory.resolve("Documents").canonicalFile
// Keep generated classes outside Documents, which macOS can sync through iCloud.
if (System.getProperty("os.name") == "Mac OS X" &&
    appDirectory.toPath().startsWith(documentsDirectory.toPath())
) {
    val checkoutId = UUID.nameUUIDFromBytes(appDirectory.path.toByteArray())
    layout.buildDirectory.set(userDirectory.resolve("Library/Caches/DompetQ/$checkoutId"))
}

android {
    namespace = "com.example.dompetq"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.dompetq"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.auth)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
