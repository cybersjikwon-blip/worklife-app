plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "kr.worklife"
    compileSdk = 34

    defaultConfig {
        applicationId = "kr.worklife.app"
        minSdk = 29          // Android 10 — 2020년 이후 갤럭시 전 기종
        targetSdk = 34
        // GitHub Actions가 실행 번호를 넣어줌 (-PversionCode=N) → 릴리즈마다 자동 증가
        val vc = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionCode = vc
        versionName = "1.0.$vc"
    }

    // 고정 서명키: 새 버전 APK를 덮어 설치해도 데이터가 유지됨 (빌드마다 키가 바뀌면 삭제 후 재설치해야 함)
    signingConfigs {
        create("shared") {
            storeFile = file("worklife.jks")
            storePassword = "worklife"
            keyAlias = "worklife"
            keyPassword = "worklife"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("shared") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    // 카드 문자 화면 캡처 글자인식 (기기 안에서만 처리, 인터넷 불필요)
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    // 로또 용지 QR 스캔 (구글 스캐너 화면, 카메라 권한 불필요)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // 서버(Firebase): 구글 로그인 + 기록 백업·동기화
    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-storage")
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    testImplementation("junit:junit:4.13.2")
}

// google-services.json(GitHub Secrets에서 빌드 때만 생성)이 있을 때만 Firebase 연결.
// 없으면 서버 기능만 꺼진 채로 정상 빌드됨
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")
