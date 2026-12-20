// 根构建脚本：只声明 AGP 与 Kotlin 插件版本。
// 关键：AGP 9.x 自带内置 Kotlin，但版本低于 COUI-Kit（Kotlin 2.4.20 编译）的元数据要求，
// 必须显式声明 org.jetbrains.kotlin.android 与 compose 插件版本，否则 app 模块会用 2.2.0 编译，
// 报 "Class 'kotlin.Unit' was compiled with an incompatible version of Kotlin"。
plugins {
    id("com.android.application") version "9.2.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
