import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.models.ProductRelease
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.changelog")
    id("org.jetbrains.intellij.platform")
}

// 以 2026.1 首个正式版编译，禁止使用后续补丁才提供的 API。
val minimumIdea = "2026.1"
val minimumBuild = "261.22158.277"
val localSdk = providers.gradleProperty("lessplain.sdk").orNull

// 更多说明：https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html
dependencies {
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.13.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly(libs.junit)
    implementation("org.xerial:sqlite-jdbc:3.49.1.0")
    implementation("org.eclipse.elk:org.eclipse.elk.core:0.12.0")
    implementation("org.eclipse.elk:org.eclipse.elk.graph:0.12.0")
    implementation("org.eclipse.elk:org.eclipse.elk.alg.layered:0.12.0")

    // IntelliJ Platform Gradle 插件的依赖扩展：https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        if (localSdk == null) intellijIdea(minimumIdea) else {
            val home = file(localSdk)
            require(home.resolve("build.txt").readText().trim() == "IU-$minimumBuild") {
                "本地 SDK 必须是 IDEA $minimumIdea 正式版（IU-$minimumBuild）"
            }
            local(home)
        }
        testFramework(TestFrameworkType.Platform)
        bundledPlugin("org.intellij.plugins.markdown")
        bundledPlugin("com.intellij.mcpServer")

        // 在此添加编译所需的插件依赖，例如：
        // bundledPlugin("com.intellij.java")
    }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = minimumBuild
        }
    }
    pluginVerification {
        failureLevel = listOf(
            VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
            VerifyPluginTask.FailureLevel.MISSING_DEPENDENCIES,
            VerifyPluginTask.FailureLevel.INVALID_PLUGIN,
            VerifyPluginTask.FailureLevel.INTERNAL_API_USAGES,
        )
        ides {
            current()
            // 随 JetBrains 正式发布列表滚动，覆盖每条受支持的平台分支。
            select {
                types = listOf(IntelliJPlatformType.IntellijIdea)
                channels = listOf(ProductRelease.Channel.RELEASE)
                sinceBuild = minimumBuild
            }
        }
    }
}

// 开发沙箱可使用较新的 IDE，同时保留插件最低平台版本 261。
intellijPlatformTesting.runIde.register("runIdeLatest") {
    version = providers.gradleProperty("lessplain.runIdeVersion").orElse("latest")
    plugins { bundledPlugin("com.intellij.mcpServer") }
}

// Gradle 准备下一次运行时，保留通过沙箱 IDE 界面安装的插件。
// 开发中的插件始终由本次构建替换。
tasks.withType<org.gradle.api.tasks.Sync>().configureEach {
    if (name == "prepareSandbox_runIde" || name == "prepareSandbox_runIdeLatest") {
        preserve {
            include("**/*")
            exclude("${project.name}/**")
        }
    }
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnitPlatform {
        if (providers.gradleProperty("graphBenchmark").orNull == null) excludeTags("benchmark")
    }
}
