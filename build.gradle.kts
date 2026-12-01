plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.ktlint) apply false
}

tasks.named<Wrapper>("wrapper") {
    gradleVersion = "9.9.2"
    distributionType = Wrapper.DistributionType.BIN
}
