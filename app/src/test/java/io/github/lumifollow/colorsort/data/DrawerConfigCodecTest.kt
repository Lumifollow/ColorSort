package io.github.lumifollow.colorsort.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerConfigCodecTest {

    /** 带 2 空格缩进的导出 JSON 形态。 */
    private val legacyExport = """
        {
          "categories": [
            {
              "alias": "tools",
              "title": "工具",
              "packages": [
                "com.a.b",
                "com.c.d"
              ]
            },
            {
              "alias": "games",
              "title": "游戏",
              "packages": []
            }
          ]
        }
    """.trimIndent()

    @Test
    fun 原样读回导出内容() {
        val result = DrawerConfigCodec.decode(legacyExport)

        assertTrue(result.report.lossless)
        assertEquals(2, result.config.categories.size)
        assertEquals("tools", result.config.categories[0].alias)
        assertEquals("工具", result.config.categories[0].title)
        assertEquals(listOf("com.a.b", "com.c.d"), result.config.categories[0].packages)
        assertEquals("游戏", result.config.categories[1].title)
        assertEquals(emptyList<String>(), result.config.categories[1].packages)
    }

    @Test
    fun 派生索引符合预期() {
        val config = DrawerConfigCodec.decodeConfig(legacyExport)
        assertEquals(mapOf("com.a.b" to "tools", "com.c.d" to "tools"), config.packageToCategory)
        assertEquals(mapOf("tools" to "工具", "games" to "游戏"), config.categoryTitles)
        assertEquals(listOf("com.a.b", "com.c.d"), config.categoryPackages["tools"])
    }

    @Test
    fun 编码后再解码完全等价() {
        val first = DrawerConfigCodec.decodeConfig(legacyExport)
        val encoded = DrawerConfigCodec.encode(first, pretty = true)
        val second = DrawerConfigCodec.decodeConfig(encoded)

        assertEquals(first, second)
        // 二次编码必须字节稳定（可直接用于 diff / 快照测试）
        assertEquals(encoded, DrawerConfigCodec.encode(second, pretty = true))
    }

    @Test
    fun 编码形态匹配字段顺序与缩进() {
        val encoded = DrawerConfigCodec.encode(
            DrawerConfig(listOf(ColorSortRule("tools", "工具", listOf("com.a.b")))),
            pretty = true
        )
        val expected = """
            {
              "categories": [
                {
                  "alias": "tools",
                  "title": "工具",
                  "packages": [
                    "com.a.b"
                  ]
                }
              ]
            }
        """.trimIndent()
        assertEquals(expected, encoded)
    }

    @Test
    fun 空JSON与空串返回空配置且不报错() {
        assertTrue(DrawerConfigCodec.decode(null).config.isEmpty)
        assertTrue(DrawerConfigCodec.decode("").config.isEmpty)
        assertTrue(DrawerConfigCodec.decode("   ").config.isEmpty)
        assertTrue(DrawerConfigCodec.decode("{}").config.isEmpty)
        assertTrue(DrawerConfigCodec.decode("""{"categories":[]}""").config.isEmpty)
    }

    @Test
    fun 损坏JSON退化为空配置并记录错误() {
        val result = DrawerConfigCodec.decode("""{"categories":[{"alias":"tools",""")
        assertTrue(result.config.isEmpty)
        assertNotNull(result.report.error)
        assertFalse(result.report.lossless)
    }

    @Test
    fun 顶层不是对象时退化为空配置() {
        val result = DrawerConfigCodec.decode("""[{"alias":"tools"}]""")
        assertTrue(result.config.isEmpty)
        assertNotNull(result.report.error)
    }

    @Test
    fun 缺alias或缺title的分类被丢弃() {
        val json = """
            {"categories":[
              {"alias":"tools","title":"工具","packages":["a"]},
              {"alias":"","title":"空别名","packages":[]},
              {"alias":"notitle","packages":[]},
              {"title":"无别名","packages":[]}
            ]}
        """.trimIndent()
        val result = DrawerConfigCodec.decode(json)

        assertEquals(1, result.config.categories.size)
        assertEquals(3, result.report.droppedCategories.size)
        assertFalse(result.report.lossless)
    }

    @Test
    fun 空白与空串包名被丢弃其余保留顺序与重复() {
        val json = """{"categories":[{"alias":"t","title":"T","packages":[" com.a ","","   ","com.b","com.a"]}]}"""
        val result = DrawerConfigCodec.decode(json)

        assertEquals(listOf("com.a", "com.b", "com.a"), result.config.categories[0].packages)
        assertEquals(2, result.report.droppedPackages)
    }

    @Test
    fun packages非数组时不崩溃() {
        val json = """{"categories":[{"alias":"t","title":"T","packages":"com.a"}]}"""
        val result = DrawerConfigCodec.decode(json)
        assertEquals(1, result.config.categories.size)
        assertEquals(emptyList<String>(), result.config.categories[0].packages)
        assertEquals(1, result.report.malformedPackages)
    }

    @Test
    fun categories中的非对象元素被跳过() {
        val json = """{"categories":[1,"x",{"alias":"t","title":"T","packages":[]}]}"""
        val result = DrawerConfigCodec.decode(json)
        assertEquals(1, result.config.categories.size)
        assertEquals(2, result.report.nonObjectCategories)
    }

    @Test
    fun 未知字段只记录不报错也不影响解析() {
        val json = """{"version":2,"categories":[{"alias":"t","title":"T","packages":[],"icon":"x"}]}"""
        val result = DrawerConfigCodec.decode(json)
        assertEquals(listOf("version"), result.report.unknownRootKeys)
        assertEquals(listOf("icon"), result.report.unknownCategoryKeys)
        assertEquals(1, result.config.categories.size)
    }

    @Test
    fun 重复alias在解码阶段不合并只在索引中后写覆盖() {
        val json = """
            {"categories":[
              {"alias":"dup","title":"一","packages":["a"]},
              {"alias":"dup","title":"二","packages":["b"]}
            ]}
        """.trimIndent()
        val config = DrawerConfigCodec.decodeConfig(json)

        assertEquals(2, config.categories.size)
        assertEquals("二", config.categoryTitles["dup"])
        assertEquals(listOf("b"), config.categoryPackages["dup"])
        assertEquals(mapOf("a" to "dup", "b" to "dup"), config.packageToCategory)
    }

    @Test
    fun normalized执行保存侧清洗() {
        val dirty = DrawerConfig(
            listOf(
                ColorSortRule(" tools ", " 工具 ", listOf(" com.a ", "com.a", "", "com.b")),
                ColorSortRule("  ", "空别名", listOf("x"))
            )
        )
        val clean = dirty.normalized()

        assertEquals(1, clean.categories.size)
        assertEquals("tools", clean.categories[0].alias)
        assertEquals("工具", clean.categories[0].title)
        assertEquals(listOf("com.a", "com.b"), clean.categories[0].packages)
    }

    @Test
    fun assignPackage移动到目标分类并保持唯一() {
        val config = DrawerConfig(
            listOf(
                ColorSortRule("tools", "工具", listOf("com.a", "com.b")),
                ColorSortRule("games", "游戏", listOf("com.c"))
            )
        )
        val moved = config.assignPackage("com.a", "games")

        assertEquals(listOf("com.b"), moved.categoryPackages["tools"])
        assertEquals(listOf("com.c", "com.a"), moved.categoryPackages["games"])
    }

    @Test
    fun EMPTY_JSON可被自己解析且为空() {
        assertTrue(DrawerConfigCodec.decode(DrawerConfigCodec.EMPTY_JSON).config.isEmpty)
    }

    @Test
    fun 记忆的抽屉顺序随配置JSON往返且格式稳定() {
        val original = DrawerConfig(
            categories = listOf(ColorSortRule("tools", "工具", listOf("com.a.b"))),
            categoryOrder = linkedMapOf("tools" to 2, "custom" to 0, "other" to 200)
        )
        val encoded = DrawerConfigCodec.encode(original, pretty = true)
        assertTrue(encoded.contains("\"category_order\": {"))
        assertTrue(encoded.contains("\"tools\": 2"))

        val decoded = DrawerConfigCodec.decode(encoded)
        assertTrue(decoded.report.lossless)
        assertEquals(original.categoryOrder, decoded.config.categoryOrder)
        assertEquals(original, decoded.config)
        assertEquals(encoded, DrawerConfigCodec.encode(decoded.config, pretty = true))
    }

    @Test
    fun category_order是已知根字段且非法项被忽略() {
        val json = """
            {
              "categories": [{"alias":"tools","title":"工具","packages":[]}],
              "category_order": {"tools": 1, "games": "2", "": 3, "bad": "x"}
            }
        """.trimIndent()
        val result = DrawerConfigCodec.decode(json)
        assertTrue(result.report.unknownRootKeys.isEmpty())
        assertEquals(mapOf("tools" to 1, "games" to 2), result.config.categoryOrder)
    }
}
