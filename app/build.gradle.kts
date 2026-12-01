import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

plugins {
    kotlin("android")
    kotlin("kapt")
    id("com.android.application")
}

val rootTunSource = layout.projectDirectory.file("src/main/root/open_tun.c")
val rootTunLibs = layout.buildDirectory.dir("generated/rootTunLibs")
val rootTunNdk = androidComponents.sdkComponents.ndkDirectory
val buildRootTun = tasks.register("buildRootTun") {
    inputs.file(rootTunSource)
    inputs.property("ndkVersion", android.ndkVersion)
    outputs.dir(rootTunLibs)
    doLast {
        val compilerDir = rootTunNdk.get().dir("toolchains/llvm/prebuilt").asFile
            .listFiles()?.singleOrNull { it.isDirectory }
            ?: error("Android NDK LLVM toolchain not found")
        val windows = System.getProperty("os.name").startsWith("Windows")
        val compiler = compilerDir.resolve(if (windows) "bin/clang.exe" else "bin/clang")
        val targets = mapOf(
            "arm64-v8a" to "aarch64-linux-android21",
            "armeabi-v7a" to "armv7a-linux-androideabi21",
            "x86" to "i686-linux-android21",
            "x86_64" to "x86_64-linux-android21",
        )
        targets.forEach { (abi, target) ->
            val output = rootTunLibs.get().file("$abi/libcmfa_root_tun.so").asFile
            output.parentFile.mkdirs()
            exec {
                commandLine(compiler, "--target=$target", "-Wall", "-Wextra", "-Werror",
                    "-O2", "-fPIE", "-pie", "-Wl,-z,max-page-size=16384",
                    rootTunSource.asFile, "-o", output)
            }
        }
    }
}

android {
    sourceSets["main"].jniLibs.srcDir(rootTunLibs)
    // The package installer extracts executables stored under lib/<abi>.
    packaging.jniLibs.useLegacyPackaging = true
}

tasks.named("preBuild") {
    dependsOn(buildRootTun)
}

dependencies {
    compileOnly(project(":hideapi"))

    implementation(project(":core"))
    implementation(project(":service"))
    implementation(project(":design"))
    implementation(project(":common"))

    implementation(libs.kotlin.coroutine)
    implementation(libs.kotlin.serialization.json)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.coordinator)
    implementation(libs.androidx.recyclerview)
    implementation(libs.google.material)
    implementation(libs.quickie.bundled)
    implementation(libs.androidx.activity.ktx)
}

tasks.getByName("clean", type = Delete::class) {
    delete(file("release"))
}

val geoFilesDownloadDir = "src/main/assets"

task("downloadGeoFiles") {

    val geoFilesUrls = mapOf(
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip.metadb" to "geoip.metadb",
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geosite.dat" to "geosite.dat",
        // "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/country.mmdb" to "country.mmdb",
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/GeoLite2-ASN.mmdb" to "ASN.mmdb",
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/BundleMRS.7z" to "BundleMRS.7z",
    )

    doLast {
        geoFilesUrls.forEach { (downloadUrl, outputFileName) ->
            val url = URL(downloadUrl)
            val outputPath = file("$geoFilesDownloadDir/$outputFileName")
            outputPath.parentFile.mkdirs()
            url.openStream().use { input ->
                Files.copy(input, outputPath.toPath(), StandardCopyOption.REPLACE_EXISTING)
                println("$outputFileName downloaded to $outputPath")
            }
        }
    }
}

afterEvaluate {
    val downloadGeoFilesTask = tasks["downloadGeoFiles"]

    tasks.forEach {
        if (it.name.startsWith("assemble")) {
            it.dependsOn(downloadGeoFilesTask)
        }
    }
}

tasks.getByName("clean", type = Delete::class) {
    delete(file(geoFilesDownloadDir))
}