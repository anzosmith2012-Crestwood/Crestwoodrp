// [v52] imports explicites : dans ce script, "java." designe l'extension Gradle "java", pas le package
//       (erreur GitHub Actions "Unresolved reference: security / io").
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
}

android {
    compileSdk = 36

    namespace = "com.gta.game"

    defaultConfig {
        applicationId = "com.crestwoodroleplay"
        minSdk = 28
        targetSdk = 36
        versionCode = 4
        versionName = "2.11-crestwood"

        multiDexEnabled = true

        ndk {
            abiFilters.add("arm64-v8a")
            abiFilters.add("armeabi-v7a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // SIGNATURE FIXE (debug ET release) : sans elle, chaque build GitHub Actions signe avec une
    // nouvelle cle de debug et les joueurs doivent desinstaller l'appli a chaque mise a jour.
    signingConfigs {
        create("crestwood") {
            storeFile = file("crestwood-debug.jks")
            storePassword = "crestwood50"
            keyAlias = "crestwood"
            keyPassword = "crestwood50"
        }
    }

    packaging {
        jniLibs {
            excludes.add("META-INF/*")
        }
        resources {
            excludes.add("META-INF/*")
        }
    }

    ndkVersion = "26.2.11394342"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    applicationVariants.all {
        outputs.all {
            val apkName = "CrestwoodRP-${buildType.name}.apk"
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName = apkName
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("crestwood")
            isDebuggable = true
            isJniDebuggable = true
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
        release {
            signingConfig = signingConfigs.getByName("crestwood")
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    buildFeatures {
        prefab = true
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    implementation(files("libs/sampmobilecef-1.0.0-release.aar"))
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.9.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.navigation:navigation-fragment:2.7.2")
    implementation("androidx.navigation:navigation-ui:2.7.2")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("com.google.android.play:asset-delivery:2.3.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    implementation("com.android.volley:volley:1.2.1")
    implementation("com.intuit.sdp:sdp-android:1.1.0")
    implementation("androidx.datastore:datastore-preferences:1.0.0")
    implementation("androidx.datastore:datastore-core:1.0.0")
    implementation("org.ini4j:ini4j:0.5.4")
    implementation("com.github.bumptech.glide:glide:4.15.1")
    annotationProcessor("com.github.bumptech.glide:compiler:4.15.1")
    implementation("androidx.lifecycle:lifecycle-process:2.6.2")
    implementation("com.joom.paranoid:paranoid-gradle-plugin:0.3.14")
    implementation("com.bytedance.android:shadowhook:1.0.10")
    implementation("androidx.multidex:multidex:2.0.1")
    implementation("com.github.amitshekhariitbhu:PRDownloader:1.0.2")
}

// [v47] PAGES PROTEGEES : les .html .js .css .json de NOS dossiers d'assets sont chiffres dans l'APK
//       ("CWX1" + IV 16 octets + AES/CTR). L'appli les dechiffre a la volee : com.crestwood.ui.CwAssets.
//       Desactiver : ./gradlew assembleDebug -Pcrestwood.protectPages=false
fun cwEncryptAssets(dir: File, roots: Set<String>): Int {
    val seed = "Crest" + "wood" + ":" + "pa" + "ges" + ":" + "v47" + ":" + "a9F3k" + "Q7zLm2X"
    val key = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8)).copyOf(16)
    val ks = SecretKeySpec(key, "AES")
    val rnd = SecureRandom()
    val exts = setOf("html", "htm", "js", "css", "json")
    var n = 0
    dir.walkTopDown().filter { it.isFile }.forEach { f ->
        val rel = f.relativeTo(dir).invariantSeparatorsPath
        val top = rel.substringBefore('/')
        if (!roots.contains(top) || !exts.contains(f.extension.lowercase())) return@forEach
        val raw = f.readBytes()
        if (raw.size >= 4 && raw[0] == 'C'.code.toByte() && raw[1] == 'W'.code.toByte() && raw[2] == 'X'.code.toByte() && raw[3] == '1'.code.toByte()) return@forEach
        val iv = ByteArray(16)
        rnd.nextBytes(iv)
        val c = Cipher.getInstance("AES/CTR/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, ks, IvParameterSpec(iv))
        val out = ByteArrayOutputStream(raw.size + 20)
        out.write(byteArrayOf(0x43, 0x57, 0x58, 0x31))
        out.write(iv)
        out.write(c.doFinal(raw))
        f.writeBytes(out.toByteArray())
        n++
    }
    return n
}
val cwProtectPages = (project.findProperty("crestwood.protectPages")?.toString() ?: "true").toBoolean()
val cwAssetRoots: Set<String> = (file("src/main/assets").listFiles() ?: arrayOf()).filter { it.isDirectory }.map { it.name }.toSet()
tasks.configureEach {
    val tn = name
    if (cwProtectPages && tn.startsWith("merge") && tn.endsWith("Assets") && !tn.contains("Shader") && !tn.contains("Jni")) {
        doLast {
            var total = 0
            outputs.files.files.filter { it.isDirectory }.forEach { d -> total += cwEncryptAssets(d, cwAssetRoots) }
            logger.lifecycle("[crestwood] pages protegees : $total fichier(s) chiffre(s) ($tn)")
        }
    }
}
