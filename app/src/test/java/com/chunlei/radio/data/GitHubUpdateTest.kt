package com.chunlei.radio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub 版本更新纯逻辑单测（版本比较 / APK 文件名安全化；网络与安装依赖 Android 运行时） */
class GitHubUpdateTest {
    @Test
    fun versionComparisonHandlesTagsAndSegments() {
        assertTrue(GitHubUpdate.isNewerVersion("v1.26.3", "1.26.2"))
        assertTrue(GitHubUpdate.isNewerVersion("1.26.3", "1.26.2"))
        assertFalse(GitHubUpdate.isNewerVersion("v1.26.2", "1.26.2"))
        assertFalse(GitHubUpdate.isNewerVersion("v1.26.1", "1.26.2"))
        assertTrue(GitHubUpdate.isNewerVersion("v1.27.0", "1.26.9"))
        assertTrue(GitHubUpdate.isNewerVersion("v2.0", "1.99.99"))
        assertTrue(GitHubUpdate.isNewerVersion("v1.26.2.1", "1.26.2")) // 四段比三段新
        assertFalse(GitHubUpdate.isNewerVersion("v1.26.2", "1.26.2.1"))
        assertFalse(GitHubUpdate.isNewerVersion("", "1.26.2"))
        assertFalse(GitHubUpdate.isNewerVersion("abc", "1.26.2"))
        assertTrue(GitHubUpdate.isNewerVersion("v1.26.2-rc", "1.26.1"))
        assertFalse(GitHubUpdate.isNewerVersion("v1.26.2", "")) // 当前版本未知不提示更新
    }

    @Test
    fun apkNameIsSanitizedAndFallsBackToTag() {
        assertEquals("ChunLei-radio-1.26.2.apk", GitHubUpdate.sanitizeApkName("ChunLei-radio-1.26.2.apk", "v1.26.2"))
        assertEquals("my_app.apk", GitHubUpdate.sanitizeApkName("my app.apk", "v1.0"))
        assertEquals("a_b.apk", GitHubUpdate.sanitizeApkName("../../evil/../a_b.apk", "v1"))
        assertEquals("ChunLei-radio-1.2.3.apk", GitHubUpdate.sanitizeApkName("", "v1.2.3"))
        assertEquals("ChunLei-radio-1.2.3.apk", GitHubUpdate.sanitizeApkName("readme.txt", "1.2.3"))
        assertEquals("ChunLei-radio-1.2.3_4.apk", GitHubUpdate.sanitizeApkName("", "v1.2.3/4"))
        assertEquals("x.APK", GitHubUpdate.sanitizeApkName("x.APK", "v1")) // 大写扩展名按 .apk 保留
    }
}
