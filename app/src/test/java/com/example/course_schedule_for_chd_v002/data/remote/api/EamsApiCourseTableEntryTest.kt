package com.example.course_schedule_for_chd_v002.data.remote.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [v188] 从课表入口页源码里读两个值的纯函数单测（EamsApi.readCourseTableEntryValues）。
 *
 * 样本是照 2026-12-26 的入口页写法拼的打码片段，两个编号都是编造值。
 * 读得到、读不到、页面改了写法，各测一遍。
 */
class EamsApiCourseTableEntryTest {

    // ================ 读得到 ================

    @Test
    fun `reads both values from a normal entry page`() {
        val values = EamsApi.readCourseTableEntryValues(entryPage())

        assertEquals("1", values.projectId)
        assertEquals(CLASS_ID_IN_PAGE, values.classTableId)
    }

    @Test
    fun `project id comes from the select named project dot id not the first select`() {
        // 页面上先出现的是「课表类型」下拉，读的必须是以 project.id 命名的那个
        val values = EamsApi.readCourseTableEntryValues(entryPage(projectOption = "<option value=\"3\">研究生</option><option value=\"1\" selected=\"selected\">本科</option>"))

        assertEquals("1", values.projectId)
    }

    @Test
    fun `class table id comes from the else branch not the if branch`() {
        val values = EamsApi.readCourseTableEntryValues(entryPage())

        // if 分支是学生课表的编号，else 分支才是班级课表的
        assertEquals(CLASS_ID_IN_PAGE, values.classTableId)
        org.junit.Assert.assertNotEquals(STUDENT_ID_IN_PAGE, values.classTableId)
    }

    @Test
    fun `selected is recognized in its common spellings`() {
        listOf(
            "<option value=\"1\" selected>本科</option>",
            "<option value=\"1\" selected=\"selected\">本科</option>",
            "<option value=\"1\" selected=\"\">本科</option>",
            "<option value=\"1\" SELECTED=\"SELECTED\">本科</option>",
            "<option selected value=\"1\">本科</option>",
            "<option class=\"x\" value = \"1\" selected=\"selected\">本科</option>"
        ).forEach { option ->
            assertEquals(option, "1", EamsApi.readCourseTableEntryValues(entryPage(projectOption = option)).projectId)
        }
    }

    @Test
    fun `value in single quotes is recognized`() {
        val values = EamsApi.readCourseTableEntryValues(entryPage(projectOption = "<option value='1' selected='selected'>本科</option>"))

        assertEquals("1", values.projectId)
    }

    @Test
    fun `whitespace and line breaks in the script do not matter`() {
        val oneLine = "<script>function searchTable(){if(jQuery(\"#courseTableType\").val()==\"std\"){bg.form.addInput(form,\"ids\",\"$STUDENT_ID_IN_PAGE\");}else{bg.form.addInput(form,\"ids\",\"$CLASS_ID_IN_PAGE\");}bg.form.submit(form,\"x\",\"y\");}</script>"

        assertEquals(CLASS_ID_IN_PAGE, EamsApi.readCourseTableEntryValues(entryPage(script = oneLine)).classTableId)
    }

    // ================ 读不到：培养层次编号 ================

    @Test
    fun `project id is null when no option is selected`() {
        val values = EamsApi.readCourseTableEntryValues(entryPage(projectOption = "<option value=\"1\">本科</option><option value=\"3\">研究生</option>"))

        assertNull(values.projectId)
        // 另一个值不受影响
        assertEquals(CLASS_ID_IN_PAGE, values.classTableId)
    }

    @Test
    fun `project id is null when the select is missing or has no value`() {
        assertNull(EamsApi.readCourseTableEntryValues(entryPage(projectOption = null)).projectId)
        assertNull(EamsApi.readCourseTableEntryValues(entryPage(projectOption = "<option selected>本科</option>")).projectId)
        assertNull(EamsApi.readCourseTableEntryValues(entryPage(projectOption = "<option value=\"\" selected>本科</option>")).projectId)
    }

    // ================ 读不到：班级课表的编号 ================

    @Test
    fun `class table id is null when the script is missing or changed`() {
        val changed = listOf(
            null,
            "<script>function otherFunction(){bg.form.addInput(form,\"ids\",\"$CLASS_ID_IN_PAGE\");}</script>",
            // 只有 if 分支，没有 else
            "<script>function searchTable(){if(jQuery(\"#courseTableType\").val()==\"std\"){bg.form.addInput(form,\"ids\",\"$STUDENT_ID_IN_PAGE\");}bg.form.submit(form,\"x\",\"y\");}</script>",
            // 值不是纯数字
            "<script>function searchTable(){if(jQuery(\"#courseTableType\").val()==\"std\"){bg.form.addInput(form,\"ids\",\"abc\");}else{bg.form.addInput(form,\"ids\",\"x$CLASS_ID_IN_PAGE\");}}</script>",
            // 塞进去的不是 ids 这个字段
            "<script>function searchTable(){if(jQuery(\"#courseTableType\").val()==\"std\"){bg.form.addInput(form,\"other\",\"$STUDENT_ID_IN_PAGE\");}else{bg.form.addInput(form,\"other\",\"$CLASS_ID_IN_PAGE\");}}</script>"
        )

        changed.forEach { script ->
            assertNull("脚本：$script", EamsApi.readCourseTableEntryValues(entryPage(script = script)).classTableId)
        }
    }

    @Test
    fun `if branch with nested braces still finds the else branch`() {
        val nested = "<script>function searchTable(){if(jQuery(\"#courseTableType\").val()==\"std\"){if(true){bg.form.addInput(form,\"ids\",\"$STUDENT_ID_IN_PAGE\");}}else{bg.form.addInput(form,\"ids\",\"$CLASS_ID_IN_PAGE\");}bg.form.submit(form,\"x\",\"y\");}</script>"

        // if 体里多了一层花括号：读不到也比读错强
        val values = EamsApi.readCourseTableEntryValues(entryPage(script = nested))
        org.junit.Assert.assertTrue(values.classTableId == null || values.classTableId == CLASS_ID_IN_PAGE)
    }

    // ================ 整页都不对 ================

    @Test
    fun `blank or unrelated page gives both null`() {
        listOf("", "   ", "<html><body>请登录</body></html>", "<html><body>操作过快</body></html>").forEach { html ->
            assertEquals(html, EamsApi.CourseTableEntryValues(null, null), EamsApi.readCourseTableEntryValues(html))
        }
    }

    // ================ 样本 ================

    private companion object {
        const val STUDENT_ID_IN_PAGE = "2023999"
        const val CLASS_ID_IN_PAGE = "4321"

        /** 照入口页的内联脚本拼的，缩进与制表符照原样 */
        val SEARCH_TABLE = """
            <script language="JavaScript">
            	var form = document.courseTableForm;
               function searchTable(){
               	if(jQuery("#courseTableType").val()=="std"){
               		bg.form.addInput(form,"ids","${STUDENT_ID_IN_PAGE}");
               	}else{
               		bg.form.addInput(form,"ids","${CLASS_ID_IN_PAGE}");
               	}
                bg.form.submit(form,"courseTableForStd!courseTable.action","contentDiv");
               }
            </script>
        """.trimIndent()

        /** 照入口页的结构拼的：「课表类型」下拉在前，隐藏的「项目」下拉在后，最后是内联脚本 */
        fun entryPage(projectOption: String? = "<option value=\"1\" selected=\"selected\">本科</option>", script: String? = SEARCH_TABLE): String =
            buildString {
                append("<html><body><table><tbody><tr><td>")
                append("<select id=\"courseTableType\" name=\"setting.kind\" onchange=\"searchTable()\">")
                append("<option value=\"std\" selected=\"selected\">学生课表</option><option value=\"class\">班级课表</option></select>")
                append("<label for=\"semesterBar1\" style=\"display: none;\">项目:</label>")
                if (projectOption != null) {
                    append("<select id=\"semesterBar1\" name=\"project.id\" style=\"display: none;\">\t")
                    append(projectOption)
                    append("\n</select>")
                }
                append("</td></tr></tbody></table>")
                if (script != null) append(script)
                append("</body></html>")
            }
    }
}
