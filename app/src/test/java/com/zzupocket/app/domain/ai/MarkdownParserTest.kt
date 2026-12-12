package com.zzupocket.app.domain.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun `解析标题段落列表引用与分隔线`() {
        val blocks = MarkdownParser.parse(
            """
            ## 今日速览

            第一段介绍。

            - **重点**：报名截止 11 月 30 日
            - 地点：综合管理中心

            1. 第一步
            2. 第二步

            > 以官网原文为准

            ---
            """.trimIndent(),
        )

        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(2, (blocks[0] as MarkdownBlock.Heading).level)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
        assertEquals(2, (blocks[2] as MarkdownBlock.Bullet).items.size)
        assertEquals(2, (blocks[3] as MarkdownBlock.Numbered).items.size)
        assertTrue(blocks[4] is MarkdownBlock.Quote)
        assertEquals(MarkdownBlock.Divider, blocks[5])
    }

    @Test
    fun `围栏代码保留首行缩进并规范化语言标签`() {
        val blocks = MarkdownParser.parse("``` python \t\n    first()\n    second()\n```")

        assertEquals(
            listOf(MarkdownBlock.Code("python", "    first()\n    second()")),
            blocks,
        )
    }

    @Test
    fun `围栏代码保留首尾空行及行内空白`() {
        val expected = "\n\talpha  \n    beta\t \n\n"
        val blocks = MarkdownParser.parse("```text\n" + expected + "\n```\n\n代码后的说明。")

        assertEquals(
            listOf(
                MarkdownBlock.Code("text", expected),
                MarkdownBlock.Paragraph("代码后的说明。"),
            ),
            blocks,
        )
    }

    @Test
    fun `围栏代码原样保留且不吞掉后续段落`() {
        val blocks = MarkdownParser.parse(
            """
            ```json
            {"a": 1}
            ```

            代码之后的说明。
            """.trimIndent(),
        )

        assertEquals(2, blocks.size)
        val code = blocks[0] as MarkdownBlock.Code
        assertEquals("json", code.language)
        assertEquals("{\"a\": 1}", code.code)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
    }

    @Test
    fun `日期小数和版本号不会被当作列表编号`() {
        listOf("2026.12.09 报名截止", "3.5 小时", "1.2.3 版本更新").forEach { text ->
            assertEquals(text, listOf(MarkdownBlock.Paragraph(text)), MarkdownParser.parse(text))
        }
    }

    @Test
    fun `无序列表中的小数续行保留完整数字`() {
        val blocks = MarkdownParser.parse("- 时长\n  3.5 小时\n- 地点：图书馆")
        assertEquals(
            listOf(MarkdownBlock.Bullet(listOf("时长 3.5 小时", "地点：图书馆"))),
            blocks,
        )
    }

    @Test
    fun `有序列表保留空白分隔和紧凑括号顿号写法`() {
        val blocks = MarkdownParser.parse("1. 第一步\n2)第二步\n3、第三步\n4.\t第四步")
        assertEquals(
            listOf(MarkdownBlock.Numbered(listOf("第一步", "第二步", "第三步", "第四步"))),
            blocks,
        )
    }

    @Test
    fun `普通段落合并连续行`() {
        val blocks = MarkdownParser.parse("第一行\n第二行\n\n下一段")
        assertEquals(2, blocks.size)
        assertEquals("第一行 第二行", (blocks[0] as MarkdownBlock.Paragraph).text)
    }
}
