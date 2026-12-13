plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.funlibs"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // The live Fun Libs listing: this app ships as the next version of the Expo app (fun-libs-5), signed with
        // the same upload key, so version codes must stay above the Expo app's last one (67).
        applicationId = "com.asgalb.FunLibs"
        minSdk = 24
        targetSdk = 36
        // CI passes the run number in (like the iOS build number, 1000 + run); local builds are 100.
        versionCode = (System.getenv("VERSION_CODE") ?: "100").toInt()
        versionName = "6.0.0"
        // The Expo app's AdMob app. Debug builds still request Google's test ad units (Ads.kt, NativeAds.kt).
        manifestPlaceholders["admobAppId"] = "ca-app-pub-5996643289244524~6253739428"

        // Firebase Cloud Messaging (push notifications), set up from app/google-services.json, the file Firebase's
        // console gives for this app (docs/push-notifications.md). Read here instead of through the Google Services
        // plugin, so the app still builds without it: it just doesn't get notifications.
        val googleServices = file("google-services.json")
        if (googleServices.exists()) {
            @Suppress("UNCHECKED_CAST")
            val root = groovy.json.JsonSlurper().parse(googleServices) as Map<String, Any?>
            val project = root["project_info"] as Map<String, Any?>
            val client = (root["client"] as List<Map<String, Any?>>).first { c ->
                val info = c["client_info"] as Map<String, Any?>
                (info["android_client_info"] as Map<String, Any?>)["package_name"] == applicationId
            }
            val appId = (client["client_info"] as Map<String, Any?>)["mobilesdk_app_id"] as String
            val apiKey = ((client["api_key"] as List<Map<String, Any?>>).first())["current_key"] as String
            resValue("string", "google_app_id", appId)
            resValue("string", "google_api_key", apiKey)
            resValue("string", "gcm_defaultSenderId", project["project_number"].toString())
            resValue("string", "project_id", project["project_id"].toString())
        }
    }

    signingConfigs {
        // CI signs release builds with the upload key from its secrets (see android/README.md).
        create("upload") {
            val keystore = System.getenv("ANDROID_KEYSTORE_PATH")
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (System.getenv("ANDROID_KEYSTORE_PATH") != null) signingConfig = signingConfigs.getByName("upload")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        // Firebase's values from google-services.json (defaultConfig).
        resValues = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.auth)
    implementation(libs.ktor.client.okhttp)

    implementation(libs.play.services.ads)
    implementation(libs.ump)
    implementation(libs.revenuecat)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.quickjs.android)
    implementation(libs.firebase.messaging)

    testImplementation(libs.junit)
}
