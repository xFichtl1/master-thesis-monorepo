plugins {
    `java-gradle-plugin`
    `maven-publish`
}

group = "org.hyrts.next"
version = "0.1.0-SNAPSHOT"

repositories {
    mavenLocal() // hyrts-core / hyrts-agent from the Maven reactor build
    mavenCentral()
}

dependencies {
    implementation("org.hyrts.next:hyrts-core:0.1.0-SNAPSHOT")
}

val functionalTest: SourceSet = sourceSets.create("functionalTest")

configurations["functionalTestImplementation"].extendsFrom(configurations["implementation"])
configurations["functionalTestRuntimeOnly"].extendsFrom(configurations["runtimeOnly"])

dependencies {
    "functionalTestImplementation"(gradleTestKit())
    "functionalTestImplementation"(platform("org.junit:junit-bom:5.12.2"))
    "functionalTestImplementation"("org.junit.jupiter:junit-jupiter")
    "functionalTestRuntimeOnly"("org.junit.platform:junit-platform-launcher")
}

gradlePlugin.testSourceSets(functionalTest)

val functionalTestTask = tasks.register<Test>("functionalTest") {
    description = "Runs the Gradle TestKit functional tests."
    group = "verification"
    testClassesDirs = functionalTest.output.classesDirs
    classpath = functionalTest.runtimeClasspath
    useJUnitPlatform()
    maxParallelForks = 1
    testLogging { showStandardStreams = true }
}

tasks.named("check") { dependsOn(functionalTestTask) }

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}
tasks.withType<JavaCompile>().configureEach {
    options.release = 8
}

gradlePlugin {
    plugins {
        create("hyrts") {
            id = "org.hyrts.next"
            implementationClass = "org.hyrts.next.gradle.HyRtsPlugin"
            displayName = "HyRTS Next"
            description = "Hybrid regression test selection (HyRTS) for Gradle test tasks"
        }
    }
}
