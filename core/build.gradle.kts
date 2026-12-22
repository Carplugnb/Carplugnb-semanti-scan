plugins { id("org.jetbrains.kotlin.jvm") }

kotlin { jvmToolchain(17) }

// 외부 테스트 라이브러리 없이 도는 자체 검사 (가상 ELM327 로 전체 흐름 확인)
tasks.register<JavaExec>("selfTest") {
    group = "verification"
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("dev.semanti.scan.core.SelfTest")
}

// 진단 규칙과 정비 수첩을 글로 뽑아 보는 도구. 예: ./gradlew -q :core:diagCli --args="show demo"
tasks.register<JavaExec>("diagCli") {
    group = "verification"
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("dev.semanti.scan.core.DiagCli")
}
