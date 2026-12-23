package com.voicecommander.app

enum class ActionType(val label: String, val needsValue: Boolean) {
    OPEN("فتح تطبيق", true),
    TAP("ضغط على نص", true),
    TYPE("كتابة نص", true),
    SWIPE_UP("تمرير لأعلى", false),
    SWIPE_DOWN("تمرير لأسفل", false),
    SWIPE_LEFT("تمرير لليسار", false),
    SWIPE_RIGHT("تمرير لليمين", false),
    BACK("رجوع", false),
    HOME("الرئيسية", false),
    NOTIFICATIONS("فتح الإشعارات", false),
    WAIT("انتظار (ms)", true),
    STOP("إيقاف التسلسل", false)
}

data class Step(val type: ActionType, val value: String = "") {
    override fun toString() = if (value.isEmpty()) type.label else "${type.label}: $value"
}

data class Command(val phrase: String, val steps: List<Step>)

object Text {
    private val marks = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val spaces = Regex("\\s+")

    /** توحيد الكتابة العربية حتى تتطابق العبارات رغم اختلاف الهمزات والتشكيل. */
    fun normalize(s: String): String = s.lowercase()
        .replace(marks, "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace('ة', 'ه').replace('ى', 'ي')
        .replace(spaces, " ")
        .trim()
}
