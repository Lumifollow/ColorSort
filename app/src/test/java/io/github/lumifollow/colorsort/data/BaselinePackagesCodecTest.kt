package io.github.lumifollow.colorsort.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaselinePackagesCodecTest {

    @Test
    fun 解析紧凑数组() {
        assertEquals(
            setOf("com.a", "com.b"),
            BaselinePackagesCodec.decodePackages("""["com.a","com.b"]""")
        )
    }

    @Test
    fun 空白与重复包名被规整() {
        assertEquals(
            setOf("com.a"),
            BaselinePackagesCodec.decodePackages("""[" com.a ","com.a","","   "]""")
        )
    }

    @Test
    fun 空输入与损坏输入返回空集合() {
        assertTrue(BaselinePackagesCodec.decodePackages(null).isEmpty())
        assertTrue(BaselinePackagesCodec.decodePackages("").isEmpty())
        assertTrue(BaselinePackagesCodec.decodePackages("{}").isEmpty())
        assertTrue(BaselinePackagesCodec.decodePackages("[1,2").isEmpty())
    }

    @Test
    fun 编码为紧凑且排序去重() {
        assertEquals(
            """["com.a","com.z"]""",
            BaselinePackagesCodec.encodePackages(listOf("com.z", "com.a", "com.a", " "))
        )
    }

    @Test
    fun 编码解码往返一致() {
        val packages = setOf("com.android.settings", "com.tencent.mm", "com.a.b")
        val json = BaselinePackagesCodec.encodePackages(packages)
        assertEquals(packages, BaselinePackagesCodec.decodePackages(json))
    }
}
