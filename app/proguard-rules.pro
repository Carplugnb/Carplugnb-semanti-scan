# 공개 소스라 이름을 숨길 까닭이 없어요. 꺼짐 기록(현장 기록)을 그대로 읽을 수 있게 이름과 줄 번호를 남겨요
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# LiteRT-LM: C++ 쪽에서 이름으로 부르는 자바 클래스와 메서드
-keep class com.google.ai.edge.litertlm.** { *; }

# PDF 글자 꺼내기(pdfbox-android)가 고르는 JPEG2000·암호화 라이브러리는 없어도 돼요
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**

# 네트워크 라이브러리가 고르는 선택 기능
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
