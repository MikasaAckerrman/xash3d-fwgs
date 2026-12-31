plugins {
	`java-library`
}

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(17)
	}

	sourceCompatibility = JavaVersion.VERSION_17
	targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
	options.release = 17
	options.encoding = "UTF-8"
}

dependencies {
	implementation(libs.javasteam)
	implementation(libs.protobuf.java)
	implementation(libs.okhttp.jvm)
	implementation(libs.gson)
}
