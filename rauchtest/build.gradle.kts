// Bedient die APK, die verteilt wird, von aussen - so wie ein Mensch: starten, tippen, lesen.
//
// Die Geraetetests in :app pruefen einzelne Bildschirme im Debug-Build. Dass die fertige,
// gekuerzte und optimierte APK ueberhaupt laeuft, sehen sie nicht: Ob R8 zu viel entfernt
// hat, zeigt sich erst hier.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ktlint)
}

android {
    namespace = "ch.rezeptli.rauchtest"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
    // Der Test laeuft in einem eigenen Prozess. Damit braucht er nichts aus der App, und die
    // APK bleibt genau die, die auch auf ein Telefon kommt.
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        create("verteilung") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

androidComponents {
    beforeVariants { variante -> variante.enable = variante.buildType == "verteilung" }
}

ktlint {
    version.set(libs.versions.ktlint.get())
    android.set(true)
    ignoreFailures.set(false)
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
}
