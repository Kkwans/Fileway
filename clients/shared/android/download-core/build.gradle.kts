plugins { id("com.android.library") }

layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("shared/download-core"))

android {
    namespace = "io.github.kkwans.fileway.download"
    compileSdk = 37
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":media-core"))
    implementation("androidx.room:room-runtime:2.8.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
