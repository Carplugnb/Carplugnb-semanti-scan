# 줄인 앱을 에뮬레이터에서 눌러 볼 때만 더하는 규칙(-PtestRelease=true). 배포 파일에는 쓰지 않아요.
# 검사 코드는 앱 안쪽 이름을 직접 부르고, 앱에도 들어 있는 라이브러리는 검사 APK 에 따로 넣지 않아서 앱 쪽 것이 남아 있어야 해요
-keep class dev.semanti.scan.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class androidx.tracing.** { *; }
-keep class androidx.concurrent.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.annotation.** { *; }
-keep class androidx.core.** { *; }
-keep class androidx.activity.** { *; }
-keep class com.google.common.util.concurrent.** { *; }
-dontwarn **
