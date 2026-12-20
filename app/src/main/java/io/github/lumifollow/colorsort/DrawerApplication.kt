package io.github.lumifollow.colorsort

import android.app.Application
import com.itos.coui.material3.CouiMaterial3Style
import com.itos.coui.theme.Coui

/** 应用入口：使用 CouiMaterial3Style，让 COUI 组件跟随 MaterialTheme 排版与颜色。 */
class DrawerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Coui.initialize(defaultStyle = CouiMaterial3Style())
    }
}
