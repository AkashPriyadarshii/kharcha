plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // StatementXlsx (XLSX -> CSV seam): lightweight StAX-based XLSX reader on
    // Maven Central, actively maintained. Apache POI is deliberately avoided:
    // it is heavy on Android. The reader artifact is separate from the
    // fastexcel writer core since 0.20.
    implementation("org.dhatim:fastexcel-reader:0.20.4")
    // fastexcel uses javax.xml.stream (StAX) directly; android.jar ships no
    // StAX classes, so the API must be packaged or the reader dies on device
    // with NoClassDefFoundError. aalto-xml supplies the implementation, this
    // artifact supplies the javax.xml.stream API (1.2 = JDK-equivalent).
    implementation("org.apache.geronimo.specs:geronimo-stax-api_1.2_spec:1.2")
    testImplementation("junit:junit:4.13.2")
}
