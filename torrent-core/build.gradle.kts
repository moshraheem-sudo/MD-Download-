import java.util.zip.ZipFile

plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.irq.torrent.core"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    minSdk = 24
    consumerProguardFiles("consumer-rules.pro")
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        if (System.getProperty("os.name").lowercase().contains("win")) {
          val dllOut = layout.buildDirectory.file("jni-win/libtorrent4j.dll").get().asFile
          if (!dllOut.exists()) {
            val winJar = it.classpath.files.firstOrNull { f -> f.name.contains("libtorrent4j-windows") }
            if (winJar != null) {
              dllOut.parentFile.mkdirs()
              ZipFile(winJar).use { zf ->
                zf.getEntry("lib/x86_64/libtorrent4j.dll")?.let { entry ->
                  zf.getInputStream(entry).use { inp -> dllOut.outputStream().use { out -> inp.copyTo(out) } }
                }
              }
            }
          }
          if (dllOut.exists()) {
            it.systemProperty("libtorrent4j.jni.path", dllOut.absolutePath)
          }
        }
      }
    }
  }
}

dependencies {
  api(libs.libtorrent4j)
  implementation(libs.libtorrent4j.android.arm)
  implementation(libs.libtorrent4j.android.arm64)
  implementation(libs.libtorrent4j.android.x86)
  implementation(libs.libtorrent4j.android.x8664)

  api(libs.kotlinx.coroutines.core)
  api(libs.kotlinx.coroutines.android)
  api(libs.kotlinx.serialization.json)
  implementation(libs.androidx.core.ktx)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.libtorrent4j.linux)
  testImplementation(libs.libtorrent4j.windows)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.core)
}
