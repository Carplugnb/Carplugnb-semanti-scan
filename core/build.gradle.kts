plugins { id("org.jetbrains.kotlin.jvm") }

kotlin { jvmToolchain(17) }

// 외부 테스트 라이브러리 없이 도는 자체 검사 (가상 ELM327 로 전체 흐름 확인)
tasks.register<JavaExec>("selfTest") {
    group = "verification"
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("dev.semanti.scan.core.SelfTest")
}
