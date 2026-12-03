import java.util.zip.ZipFile

plugins {
  alias(libs.plugins.android.library)
}

android {
  namespace = "com.irq.torrent.service"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    minSdk = 24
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
  api(project(":torrent-core"))
  api(project(":torrent-storage"))
  api(project(":torrent-diagnostics"))

  implementation(libs.androidx.core.ktx)
  implementation(libs.okhttp)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.core)
  testImplementation(libs.libtorrent4j.linux)
  testImplementation(libs.libtorrent4j.windows)
}
