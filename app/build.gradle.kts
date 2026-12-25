plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
val updateMetadataUrl = (project.findProperty("quietlockUpdateUrl") as? String)
 ?: "https://example.com/version.json"

android {
 namespace = "dev.quietlock"
 compileSdk = 35
 ndkVersion = "27.2.12479018"
 defaultConfig {
  applicationId = "dev.quietlock"
  minSdk = 26
  targetSdk = 35
  versionCode = 1
  versionName = "1.0"
  testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  buildConfigField("String", "UPDATE_METADATA_URL", "\"${updateMetadataUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
  ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
  externalNativeBuild { cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"); targets += "quietlock_pin" } }
 }
 externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
 buildTypes {
  release { isMinifyEnabled = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"),"proguard-rules.pro") }
  create("performance") {
   initWith(getByName("release"))
   signingConfig = signingConfigs.getByName("debug")
   matchingFallbacks += "release"
  }
 }
}
dependencies {
 implementation(platform("androidx.compose:compose-bom:2024.12.01"))
 implementation("androidx.compose.material3:material3")
 implementation("androidx.activity:activity-compose:1.9.3")
 implementation("androidx.fragment:fragment-ktx:1.8.5")
 implementation("androidx.biometric:biometric:1.1.0")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 testImplementation("junit:junit:4.13.2")

 androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
 androidTestImplementation("androidx.compose.ui:ui-test-junit4")
 androidTestImplementation("androidx.test.ext:junit:1.3.0")
 androidTestImplementation("androidx.test:runner:1.7.0")
 androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
 debugImplementation("androidx.compose.ui:ui-test-manifest")
}
