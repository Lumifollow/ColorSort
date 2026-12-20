package io.github.lumifollow.colorsort.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonTest {

    @Test
    fun 解析基础类型与嵌套结构() {
        val text = """{"a":1,"b":[true,false,null],"c":{"d":"x"},"e":1.5}"""
        val root = Json.obj(Json.parse(text))!!
        assertEquals(1L, root["a"])
        assertEquals(listOf(true, false, null), Json.arr(root["b"]))
        assertEquals("x", Json.obj(root["c"])!!["d"])
        assertEquals(1.5, root["e"])
    }

    @Test
    fun 解析Unicode转义与代理对() {
        val root = Json.obj(Json.parse("""{"t":"\u5de5\u5177 \ud83d\ude00"}"""))!!
        assertEquals("工具 \uD83D\uDE00", root["t"])
    }

    @Test
    fun 转义字符往返() {
        val source = "引号\" 反斜杠\\ 换行\n 制表\t 控制\u0001"
        val encoded = Json.write(source)
        assertEquals(source, Json.parse(encoded))
    }

    @Test
    fun CJK原样输出不转义() {
        val encoded = Json.write(mapOf("title" to "工具"))
        assertTrue(encoded.contains("工具"))
    }

    @Test
    fun 空白输入返回null() {
        assertNull(Json.parse("   "))
        assertNull(Json.parse("\n\t"))
    }

    @Test(expected = Json.JsonParseException::class)
    fun 尾随垃圾字符报错() {
        Json.parse("""{"a":1} x""")
    }

    @Test(expected = Json.JsonParseException::class)
    fun 未闭合对象报错() {
        Json.parse("""{"a":1""")
    }

    @Test
    fun 空对象与空数组序列化() {
        assertEquals("{}", Json.write(LinkedHashMap<String, Any?>()))
        assertEquals("[]", Json.write(emptyList<Any?>()))
        assertEquals("{\n  \"a\": []\n}", Json.write(mapOf("a" to emptyList<Any?>()), pretty = true))
    }

    @Test
    fun 缩进为两空格且键序稳定() {
        val map = LinkedHashMap<String, Any?>()
        map["alias"] = "tools"
        map["title"] = "工具"
        map["packages"] = listOf("com.a.b")
        val encoded = Json.write(map, pretty = true)
        assertEquals(
            "{\n  \"alias\": \"tools\",\n  \"title\": \"工具\",\n  \"packages\": [\n    \"com.a.b\"\n  ]\n}",
            encoded
        )
    }
}
