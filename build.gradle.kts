plugins {
    kotlin("jvm") version "1.9.21"
    `maven-publish`
    signing
}

group = "io.authress"
version = System.getenv("VERSION") ?: "0.0.0"

repositories {
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com")
    }
}

dependencies {
    implementation(kotlin("stdlib-jdk8"))
    implementation(kotlin("reflect"))
    implementation("com.squareup.moshi:moshi-kotlin:1.15.0")
    implementation("com.squareup.moshi:moshi-adapters:1.15.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20231013")
    implementation("com.google.crypto.tink:tink:1.12.0")
    implementation("com.nimbusds:nimbus-jose-jwt:9.37.3")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.1")
}

kotlin {
    jvmToolchain(17)
}

sourceSets {
    main {
        java.srcDirs("src")
    }
    test {
        java.srcDirs("test")
    }
}

tasks.test {
    useJUnitPlatform()
}

java {
    withJavadocJar()
    withSourcesJar()
}

publishing {
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/Authress/authress-sdk.kt")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
        /**
         * Maven Central only accepts uploads through the Central Portal as a zipped bundle, so this local repository produces
         * that bundle layout (signed artifacts plus checksums) without sending anything to Maven Central.
         */
        maven {
            name = "MavenCentralBundle"
            url = uri(layout.buildDirectory.dir("maven-central-bundle"))
        }
    }
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            version = System.getenv("VERSION") ?: "0.0.0"
            pom {
                name.set("Authress SDK")
                description.set("This is the Authress SDK used to integrate with the authorization as a service provider Authress at https://authress.io.")
                url.set("https://github.com/Authress/authress-sdk.kt")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("http://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set("authress")
                        name.set("Authress Developers")
                        email.set("developers@authress.io")
                    }
                }
                scm {
                    connection.set("scm:git:git://git@github.com:Authress/authress-sdk.kt.git")
                    url.set("https://github.com/Authress/authress-sdk.kt")
                }
            }
        }
    }
}

signing {
    useInMemoryPgpKeys(System.getenv("GPG_PRIVATE_KEY"), "")
    sign(publishing.publications["mavenJava"])
}