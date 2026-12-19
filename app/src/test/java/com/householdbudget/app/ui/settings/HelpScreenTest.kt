package com.householdbudget.app.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HelpScreenTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun everySection_hasTitleAndBody() {
        assertTrue(helpSections.size >= 10)
        helpSections.forEach {
            assertTrue(context.getString(it.title).isNotBlank())
            assertTrue(context.getString(it.body).isNotBlank())
            assertTrue("사진은 한 쪽에 두 장까지", it.images.size <= 2)
            it.images.forEach { img -> assertTrue(context.resources.getResourceEntryName(img).startsWith("help_")) }
        }
    }

    // 화면 문구가 실제 앱 문구와 어긋나면 안내가 거짓이 된다.
    @Test fun body_usesTheRealButtonNames() {
        val text = helpSections.joinToString("\n") { context.getString(it.body) }
        listOf("더치페이", "다음부터 자동 기록", "기록 안 함", "나중에 할게요", "동의하고 켜기", "백업 파일 만들기", "백업에서 복원", "복원 전으로 되돌리기").forEach {
            assertTrue("안내에 '$it' 가 없어요", text.contains(it))
        }
    }
}
