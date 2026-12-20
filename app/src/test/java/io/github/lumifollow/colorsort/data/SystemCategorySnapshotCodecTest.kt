package io.github.lumifollow.colorsort.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemCategorySnapshotCodecTest {

    /** 系统分类快照形态：无 title，packages 与 apps 双写。 */
    private val snapshotJson = """
        {"categories":[
          {"alias":"tools","packages":["com.a.b","com.a.b"],"apps":[{"package":"com.a.b","title":"工具A"}]},
          {"alias":"other","packages":["com.x","com.z"],"apps":[{"package":"com.z","title":"Z"}]},
          {"alias":"suggestion","packages":["com.s"],"apps":[]},
          {"alias":"","packages":["com.bad"],"apps":[]}
        ]}
    """.trimIndent()

    @Test
    fun 解析系统快照并跳过空alias() {
        val result = SystemCategorySnapshotCodec.decode(snapshotJson)

        assertNull(result.error)
        assertEquals(3, result.snapshot.categories.size)
        assertEquals(1, result.skippedEntries)
        assertEquals(listOf("tools", "other", "suggestion"), result.snapshot.categories.map { it.alias })
    }

    @Test
    fun other分类剔除已被具体分类占用的包名() {
        val packages = SystemCategorySnapshotCodec.decodeSnapshot(snapshotJson).packagesByAlias

        assertEquals(listOf("com.a.b"), packages["tools"])
        assertEquals(listOf("com.x", "com.z"), packages["other"])
        assertEquals(listOf("com.s"), packages["suggestion"])
    }

    @Test
    fun other归一化在具体分类出现冲突时生效() {
        val json = """{"categories":[
            {"alias":"tools","packages":["com.a","com.b"],"apps":[]},
            {"alias":"other","packages":["com.a","com.c"],"apps":[]}
        ]}"""
        val packages = SystemCategorySnapshotCodec.decodeSnapshot(json).packagesByAlias
        assertEquals(listOf("com.c"), packages["other"])
    }

    @Test
    fun 应用标题索引后写覆盖前写() {
        val json = """{"categories":[
            {"alias":"a","packages":[],"apps":[{"package":"com.x","title":"旧名"}]},
            {"alias":"b","packages":[],"apps":[{"package":"com.x","title":"新名"}]}
        ]}"""
        assertEquals(mapOf("com.x" to "新名"), SystemCategorySnapshotCodec.decodeSnapshot(json).appTitles)
    }

    @Test
    fun apps缺少package或title时跳过() {
        val json = """{"categories":[{"alias":"a","packages":["com.x"],"apps":[
            {"package":"com.x"},
            {"title":"无包名"},
            {"package":"","title":"空包名"}
        ]}]}"""
        val result = SystemCategorySnapshotCodec.decode(json)

        assertEquals(1, result.snapshot.categories[0].apps.size)
        assertEquals("", result.snapshot.categories[0].apps[0].title)
        assertEquals(2, result.skippedApps)
    }

    @Test
    fun 空输入与损坏输入退化为空快照() {
        assertTrue(SystemCategorySnapshotCodec.decodeSnapshot(null).isEmpty)
        assertTrue(SystemCategorySnapshotCodec.decodeSnapshot("").isEmpty)
        assertTrue(SystemCategorySnapshotCodec.decodeSnapshot("not json").isEmpty)
        assertTrue(SystemCategorySnapshotCodec.decodeSnapshot("""{"categories":{}}""").isEmpty)
    }

    @Test
    fun 编码往返稳定() {
        val snapshot = SystemCategorySnapshotCodec.decodeSnapshot(snapshotJson)
        val encoded = SystemCategorySnapshotCodec.encode(snapshot)
        val again = SystemCategorySnapshotCodec.decodeSnapshot(encoded)

        assertEquals(snapshot.categories, again.categories)
        assertEquals(encoded, SystemCategorySnapshotCodec.encode(again))
    }

    @Test
    fun allPackages汇总全部包名() {
        val snapshot = SystemCategorySnapshotCodec.decodeSnapshot(snapshotJson)
        assertEquals(setOf("com.a.b", "com.x", "com.z", "com.s"), snapshot.allPackages)
    }
}
