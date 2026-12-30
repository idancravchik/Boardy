plugins {
    java
    application
}

tasks.withType<JavaCompile> {
    options.release.set(21)
}

application {
    mainClass.set("com.boardy.api.Main")
}

dependencies {
    implementation("io.javalin:javalin:6.6.0")
    implementation("org.slf4j:slf4j-simple:2.0.17")
}
