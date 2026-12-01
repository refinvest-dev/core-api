plugins { id("spring-adapter-conventions") }

dependencies {
    implementation(project(":tradingreview:port"))
    implementation(project(":shared:infrastructure"))
    implementation(libs.jackson.core)
    implementation(libs.jackson.databind)
    implementation(libs.spring.tx)
}
