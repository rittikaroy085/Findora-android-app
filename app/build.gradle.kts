plugins{id("com.android.application");id("org.jetbrains.kotlin.android")}
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
android{
 namespace="com.teamnebula.findora";compileSdk=34
 defaultConfig{applicationId="com.teamnebula.findora";minSdk=26;targetSdk=34;versionCode=runNumber;versionName="1.$runNumber"
  buildConfigField("int","BUILD_CODE","$runNumber")
  ndk{abiFilters+=listOf("arm64-v8a","armeabi-v7a")}}
 signingConfigs{
  create("release"){
   val p = System.getenv("KEYSTORE_PATH")
   if (p != null) {
    storeFile = file(p)
    storePassword = System.getenv("KEYSTORE_PASSWORD")
    keyAlias = System.getenv("KEY_ALIAS")
    keyPassword = System.getenv("KEY_PASSWORD")
   }
  }
 }
 buildTypes{
  release{
   signingConfig = if (System.getenv("KEYSTORE_PATH") != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
  }
 }
 buildFeatures{compose=true;buildConfig=true}
 composeOptions{kotlinCompilerExtensionVersion="1.5.14"}
 compileOptions{sourceCompatibility=JavaVersion.VERSION_17;targetCompatibility=JavaVersion.VERSION_17}
 kotlinOptions{jvmTarget="17"}
 androidResources{noCompress+=listOf("onnx")}
 packaging{resources.excludes+="/META-INF/{AL2.0,LGPL2.1}"}
}
dependencies{
 implementation(platform("androidx.compose:compose-bom:2024.06.00"))
 implementation("androidx.compose.material3:material3")
 implementation("androidx.compose.ui:ui")
 implementation("androidx.activity:activity-compose:1.9.0")
 implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
 implementation("androidx.core:core-ktx:1.13.1")
 implementation("androidx.exifinterface:exifinterface:1.3.7")
 implementation("io.coil-kt:coil-compose:2.6.0")
 implementation("io.coil-kt:coil-video:2.6.0")
 implementation("com.microsoft.onnxruntime:onnxruntime-android:1.18.0")
}
