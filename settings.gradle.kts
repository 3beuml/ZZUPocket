pluginManagement {
    repositories {
        // gradlePluginPortal 放最前：KSP、Kotlin Compose 等纯 Gradle 插件的权威源在这里，
        // 阿里云镜像不一定收录（如 com.google.devtools.ksp:2.0.21-1.0.28），
        // CI 的 Linux runner 直连官方源，必须保证能解析到。
        gradlePluginPortal()

        // 国内镜像：中国大陆直连 google()/mavenCentral() 经常超时，作为加速
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        maven("https://maven.aliyun.com/repository/public")

        // 官方源兜底
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "ZZUPocket"
include(":app")
