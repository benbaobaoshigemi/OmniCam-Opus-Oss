import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Packaging uses a fresh build tree so an older APK cannot be selected.
providers.gradleProperty("omnicamAppBuildDirectory").orNull?.let {
    layout.buildDirectory.set(rootProject.file(it))
}
val moduleRelease = Properties().also { properties ->
    rootProject.file("module/module.prop").reader(Charsets.UTF_8).use { properties.load(it) }
}
val generatedFilmAssets = layout.buildDirectory.dir("generated/film_assets")
val syncFilmAsset = tasks.register<Sync>("syncFilmAsset") {
    from(rootProject.file("module/payload/master_color/fotufilm.bin"))
    into(generatedFilmAssets)
}

/*
 * Static /odm payload identity for camera/gallery process-local mount checks.
 * CameraHWConfiguration.config and other install-time generated assets are intentionally excluded.
 */
val odmIdentityAssets = layout.buildDirectory.dir("generated/odm_identity")
val stableOdmByRole = linkedMapOf(
    "camera-config" to listOf("etc/camera/config/camera_unit_feature_config.protobuf"),
    "shared-libraries" to listOf("lib64/libAlgoInterface.so", "lib64/libmsnativefilter.so"),
    "shared-lookups" to listOf(
        "etc/camera/meishe_lut/polaroid_sdr.mslut",
        "etc/camera/meishe_lut/polaroid-layer1.rgba",
        "etc/camera/meishe_lut/polaroid-layer2.rgba",
    ),
)
val stableOdmPaths = stableOdmByRole.values.flatten()
val moduleToolsDirectory = providers.gradleProperty("omnicamModuleToolsDirectory")
val stableOdmRoot = rootProject.file("module/system/odm")
val generateOdmIdentity = tasks.register("generateOdmIdentity") {
    val manifest = odmIdentityAssets.map { it.file("essential-odm-payload.properties") }
    inputs.property("odmRoles", stableOdmByRole.map { (group, paths) -> "$group=${paths.joinToString(",")}" })
    inputs.files(stableOdmPaths.map { stableOdmRoot.resolve(it) }).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(manifest)
    doLast {
        val output = manifest.get().asFile
        output.parentFile.mkdirs()
        val lines = stableOdmPaths.map { path ->
            val file = stableOdmRoot.resolve(path)
            val size = file.length()
            require(size > 0 && file.isFile) { "Missing static module payload: $path" }
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            "$path=$size:$hash"
        }
        val groups = stableOdmByRole.map { (group, paths) -> "role.$group=${paths.joinToString(",")}" }
        output.writeText((groups + lines).joinToString("\n", postfix = "\n"), Charsets.US_ASCII)
    }
}

android {
    namespace = "local.jiege.camera"
    compileSdk = 37
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "local.jiege.camera"
        minSdk = 31
        targetSdk = 35
        versionCode = moduleRelease.getProperty("versionCode").toInt()
        versionName = moduleRelease.getProperty("version")
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_static"
                targets += "jiege_native"
                moduleToolsDirectory.orNull?.let {
                    arguments += "-DOMNICAM_MODULE_TOOLS_DIRECTORY=${rootProject.file(it).invariantSeparatorsPath}"
                    targets += "monopan_helper"
                }
            }
        }
    }

    // The keystore and its password stay outside the repository: the password comes from the Gradle property
    // omnicam.keystore.password (~/.gradle/gradle.properties) or OMNICAM_KEYSTORE_PASSWORD.
    val releaseKey = rootProject.file(providers.environmentVariable("OMNICAM_KEYSTORE").orElse("port.keystore").get())
    val releaseKeyPassword = providers.gradleProperty("omnicam.keystore.password")
        .orElse(providers.environmentVariable("OMNICAM_KEYSTORE_PASSWORD"))
    if (releaseKey.isFile && releaseKeyPassword.isPresent) signingConfigs {
        create("port") {
            storeFile = releaseKey
            storePassword = releaseKeyPassword.get()
            keyAlias = "grport"
            keyPassword = releaseKeyPassword.get()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseKey.isFile && releaseKeyPassword.isPresent) signingConfig = signingConfigs.getByName("port")
            vcsInfo.include = false
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    packaging {
        // LSPosed loads the native part straight from the APK (assets/native_init).
        jniLibs.useLegacyPackaging = false
    }

    sourceSets["main"].assets.directories.add(generatedFilmAssets.get().asFile.path)
    sourceSets["main"].assets.directories.add(odmIdentityAssets.get().asFile.path)
}

tasks.named("preBuild") {
    dependsOn(syncFilmAsset, generateOdmIdentity)
}

dependencies {
    compileOnly(files("libs/api-82.jar"))
    implementation("org.luckypray:dexkit:2.3.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("io.github.itoseo:coui:0.0.1-alpha11")
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
    implementation("io.github.itoseo:coui-icons:0.0.1-alpha11")
}

// Only the explicitly invoked offline suite compiles fixture inputs and resolves its classpath.
tasks.register("writeOfflineJvmClasspath") {
    dependsOn("compileDebugKotlin", "compileDebugJavaWithJavac")
    doLast {
        val candidates = listOf("compileDebugKotlin", "compileDebugJavaWithJavac")
            .flatMap { tasks.getByName(it).outputs.files.files }
        fun outputContaining(relative: String) =
            candidates.singleOrNull { it.resolve(relative).isFile }
                ?: throw GradleException("Cannot find production class output for $relative")
        val paths: List<File> = listOf(
            outputContaining("local/jiege/catalog/MasterLookCatalog.class"),
            outputContaining("local/jiege/settings/MasterStyles.class"),
            file("libs/api-82.jar"),
        ) + androidComponents.sdkComponents.bootClasspath.get().map { it.asFile } +
            configurations.getByName("debugRuntimeClasspath").files
        layout.buildDirectory.get().file("offline-jvm-classpath.txt").asFile
            .writeText(paths.distinct().joinToString("\n") { it.absolutePath } + "\n", Charsets.UTF_8)
    }
}
