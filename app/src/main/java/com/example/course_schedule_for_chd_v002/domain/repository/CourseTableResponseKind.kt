package com.example.course_schedule_for_chd_v002.domain.repository

/**
 * [v186] 课表数据接口回应的归类（dual-table-drawer-onboarding 契约层 §2.1「取不到的判定」）
 *
 * 班级课表取不到有四种情况：没有权限、出错页、没有课表、网络异常。前三种看回应原文判定，
 * 归类在这里；网络异常在调用处用异常处理，不进这个纯函数。登录已过期不算在这里，
 * 沿用现有的带类型的过期处理和静默重登。
 *
 * 四种之外只有一种：回应为空或只有空白，记「其它」。调用方把「正常」以外的一律按
 * 「班级课表取不到」处理，保留本地已有的班级课表。
 */
enum class CourseTableResponseKind {
    /** 回应里有课表数据对象的定义 */
    OK,

    /** 回应里有「没有权限」。这时状态码仍是 200，只能看内容 */
    NO_PERMISSION,

    /** 回应里有出错页的标记 */
    ERROR_PAGE,

    /** 没有权限与出错的标记都没有，但回应里没有课表数据对象的定义 */
    NO_TABLE,

    /** 不算上面四种：回应为空或只有空白 */
    OTHER,
}

/**
 * [v186] 判定课表数据接口的回应。纯函数：回应原文进，归类出。
 *
 * 判定顺序（构建层 S0.5）：先看「没有权限」，再看出错页标记，再看有没有课表数据对象的定义。
 * 后面的标记可能出现在前面的页面里，所以顺序不能换。
 */
object CourseTableResponseClassifier {

    private const val NO_PERMISSION_MARKER = "没有权限"

    /** 出错页标记：第一个是契约层举的例，第二个是调研记录 R1 实测到的出错页原文 */
    private val ERROR_PAGE_MARKERS = listOf("Error happened", "id to load is required")

    /** 课表数据对象的定义，页面脚本里的写法 */
    private const val TABLE_DEFINITION = "new CourseTable("

    /**
     * 判定回应
     * @param body 回应原文；网络层的异常不在这里，传空即记「其它」
     * @return 五类之一
     */
    fun classify(body: String?): CourseTableResponseKind {
        if (body.isNullOrBlank()) return CourseTableResponseKind.OTHER
        if (body.contains(NO_PERMISSION_MARKER)) return CourseTableResponseKind.NO_PERMISSION
        if (ERROR_PAGE_MARKERS.any { body.contains(it) }) return CourseTableResponseKind.ERROR_PAGE
        if (body.contains(TABLE_DEFINITION)) return CourseTableResponseKind.OK
        return CourseTableResponseKind.NO_TABLE
    }
}
