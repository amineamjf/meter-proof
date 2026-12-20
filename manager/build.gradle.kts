plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.meterproof.manager"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.meterproof.manager" // تطبيق المدير منفصل تمامًا عن تطبيق العامل
        minSdk = 28
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0.0"
    }

    signingConfigs {
        // نفس مفتاح التصحيح الثابت لتطبيق العامل: كي تُثبَّت التحديثات فوق بعضها
        getByName("debug") {
            storeFile = file("../app/debug-shared.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // اللوحة نفسها (dashboard/index.html) تُنسخ وقت البناء، فلا يوجد نسختان للصيانة
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/dash"))
}

val copyDashboard by tasks.registering(Copy::class) {
    from(rootProject.file("dashboard/index.html"))
    into(layout.buildDirectory.dir("generated/dash"))
}
tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets")) dependsOn(copyDashboard)
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
