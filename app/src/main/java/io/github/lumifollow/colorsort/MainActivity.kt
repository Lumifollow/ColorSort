package io.github.lumifollow.colorsort

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.topappbar.ProvideCouiTopAppBarBlur
import io.github.lumifollow.colorsort.ui.DrawerApp
import io.github.lumifollow.colorsort.ui.DrawerTheme

/**
 * 模块设置页入口：DrawerTheme 主题、顶栏渐进模糊与弹窗窗口背景。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            DrawerTheme(dark = dark) {
                ProvideCouiTopAppBarBlur(useComposeBlur = true) {
                    ProvideCouiMenuBackdrop(isolateContent = false) { windowSource ->
                        Box(Modifier.fillMaxSize().then(windowSource)) {
                            DrawerApp()
                        }
                    }
                }
            }
        }
    }
}
