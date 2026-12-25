plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.semanti.scan"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.semanti.scan"
        minSdk = 26
        targetSdk = 35
        // CI 실행 번호 = 빌드 번호. 앱 자체 업데이트가 이걸로 새 빌드인지 판단해요(로컬 빌드는 0)
        val buildNo = (System.getenv("GITHUB_RUN_NUMBER") ?: "0").toInt()
        versionCode = maxOf(1, buildNo)
        versionName = "0.2.$buildNo"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("int", "BUILD_NUMBER", buildNo.toString())
        buildConfigField("String", "GIT_SHA", "\"" + (System.getenv("GITHUB_SHA") ?: "local") + "\"")
        // 화면 캡처용 훅(CI 에뮬레이터 전용). 배포 APK 에서는 꺼져 있어요: gradle -Pshots=true 일 때만 켜져요
        buildConfigField("boolean", "SHOTS", (project.findProperty("shots") ?: "false").toString())
    }
    // 공개 디버그 키(비밀 아님): CI 빌드마다 서명이 같아야 태블릿에서 지우지 않고 업데이트돼요
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // 줄인 앱을 에뮬레이터에서 눌러 볼 때: gradle -PtestRelease=true :app:assembleRelease :app:assembleReleaseAndroidTest
    val testRelease = project.findProperty("testRelease") == "true"
    buildTypes {
        // 배포 APK = 릴리스 빌드(디버그보다 화면이 훨씬 매끄러워요). 안 쓰는 코드는 덜어 내요. 서명은 디버그와 같은 공개 키라 기존 설치 위에 그대로 업데이트돼요
        release {
            isMinifyEnabled = true; isShrinkResources = true; signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"); if (testRelease) proguardFiles("proguard-test.pro")
        }
    }
    if (testRelease) testBuildType = "release"
    // 배포할 때는 -Pabi=arm64-v8a,armeabi-v7a: 폰·태블릿에 쓰는 두 가지예요(오래된 32비트 기기는 기기 안 AI 만 안 돼요). 에뮬레이터용 x86_64 까지 넣으면 기기 안 AI 라이브러리 때문에 27MB 가 늘어요
    project.findProperty("abi")?.let { defaultConfig.ndk.abiFilters += it.toString().split(",") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    // 라이브러리는 눌러 담아 받는 크기를 줄여요(설치할 때 풀려요). bouncycastle 의 양자내성 암호 자료(4MB)는 PDF 를 여는 데 안 써요
    packaging { resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "org/bouncycastle/pqc/**"); jniLibs.useLegacyPackaging = true }
    // 뺀 검사는 코틀린 2.4 에서 검사기 자체가 멈추는 것들이에요(코드 문제가 아님)
    lint { checkReleaseBuilds = false; abortOnError = false; disable += setOf("FrequentlyChangingValue", "NullSafeMutableLiveData") }
    // 에뮬레이터 없이 화면을 그려 보는 검사(scripts/look.sh). 목록을 주지 않으면 돌지 않아요
    testOptions.unitTests { isIncludeAndroidResources = true; all { t ->
        t.maxHeapSize = "2g"; t.onlyIf { project.hasProperty("look") }; t.outputs.upToDateWhen { false }; t.testLogging.showStandardStreams = true
        project.findProperty("look")?.let { t.systemProperty("look.list", it) }; t.systemProperty("look.out", layout.buildDirectory.dir("look").get().asFile.path)
    } }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // Compose 런타임은 1.9 이상이어야 해요. 그 전 판은 key() 뒤에 기억해 둔 것을 잃어버려서, 폰에서 정비 수첩 찾기가 첫 목록 그대로였어요
    // 머티리얼 3 은 1.4 부터 단추·칩의 기본 모양이 바뀌어서 1.3.2 를 쓰는 묶음(2025.09.00)에, 나머지만 고침판(1.9.5)으로 올려요
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    val compose = "1.9.5"
    listOf("runtime:runtime", "ui:ui", "foundation:foundation", "animation:animation").forEach { implementation("androidx.compose.$it:$compose") }
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.materialkolor:material-kolor:2.0.0")         // 차량 브랜드 색(시드) → Material 3 색 체계
    implementation("androidx.browser:browser:1.8.0")                 // Claude 앱이 없을 때 claude.ai 사이드 시트
    implementation("com.squareup.okhttp3:okhttp:4.12.0")             // 다리 WebSocket, A모드 AI 호출
    implementation("com.github.mik3y:usb-serial-for-android:3.8.1")  // 유선 USB ELM327 (FTDI·CH340·CP210x·PL2303)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")         // 정비지침서 PDF 글자 꺼내기(기기 안에서만)
    // 기기 안 AI 모델(LiteRT-LM, 도구 호출). 0.17+ 는 Java 25 바이트코드라 AGP 8.7 로는 못 넣어서 0.16.1 로 고정
    // 0.16 은 지금 Hugging Face 에 올라온 Gemma 4 파일을 못 열어요(엔진 생성 실패). 0.19 에서 열리는 걸 확인했어요(0.20 부터는 자바 25 클래스라 지금 AGP 의 D8 이 못 읽어요)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.1")

    // 이 컴퓨터에서 화면을 그려 보는 검사(APK 에는 안 들어가요)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")

    // 데모 차량으로 화면을 실제로 눌러 보는 검사(CI 에뮬레이터 전용, APK 에는 안 들어가요)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// 컴파일러의 이 최적화를 켜 두면, 센서데이터를 띄운 폰을 눕혔다 세울 때 없는 칸을 지우려다 앱이 꺼져요(같은 글 묶음을 두 자리에서 번갈아 부르는 곳). 끄면 720번 돌려도 괜찮았어요
composeCompiler { featureFlags.add(org.jetbrains.kotlin.compose.compiler.gradle.ComposeFeatureFlag.OptimizeNonSkippingGroups.disabled()) }

// 라이브러리를 더하고 라이선스 표기(assets/licenses/index.json)를 빠뜨리면 빌드를 멈춰요
val checkLicenses by tasks.registering {
    val root = configurations.named("releaseRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }
    val index = layout.projectDirectory.file("src/main/assets/licenses/index.json"); inputs.file(index)
    doLast {
        val covers = Regex("\"covers\": \\[([^\\]]*)]").findAll(index.asFile.readText()).flatMap { m -> Regex("\"([^\"]+)\"").findAll(m.groupValues[1]).map { it.groupValues[1] } }.toList()
        val seen = mutableSetOf<String>(); val queue = ArrayDeque(listOf(root.get()))
        while (queue.isNotEmpty()) { val c = queue.removeFirst(); if (seen.add(c.id.displayName)) c.dependencies.forEach { d -> (d as? org.gradle.api.artifacts.result.ResolvedDependencyResult)?.let { queue += it.selected } } }
        val bad = seen.filter { it.count { ch -> ch == ':' } == 2 && !it.startsWith("project") && covers.none { p -> it.startsWith(p) } }
        if (bad.isNotEmpty()) throw GradleException("라이선스 표기가 없는 라이브러리: ${bad.sorted().joinToString()} — assets/licenses/index.json 에 저작자·라이선스·전문을 넣어 주세요")
        logger.lifecycle("라이선스 표기 확인: 라이브러리 ${seen.count { it.count { ch -> ch == ':' } == 2 }}개")
    }
}
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach { dependsOn(checkLicenses) }
