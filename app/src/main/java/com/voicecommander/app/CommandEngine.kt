package com.voicecommander.app

import android.os.SystemClock

/** يحوّل الكلام المسموع إلى خطوات محلياً، دون أي اتصال إضافي بالشبكة. */
class CommandEngine(private val prefs: Prefs) {

    private var armedUntil = 0L

    private val prefixes = listOf(
        "افتح " to ActionType.OPEN,
        "اضغط علي " to ActionType.TAP,
        "اضغط " to ActionType.TAP,
        "اكتب " to ActionType.TYPE
    )

    /** يزيل كلمة التنبيه. يعيد null إذا لم يكن الكلام موجهاً إلينا. */
    private fun strip(heard: String): String? {
        val text = Text.normalize(heard)
        if (!prefs.wakeEnabled) return text
        val wake = Text.normalize(prefs.wakeWord)
        if (wake.isEmpty()) return text
        if (text == wake || text.startsWith("$wake ")) return text.removePrefix(wake).trim()
        return if (SystemClock.elapsedRealtime() < armedUntil) text else null
    }

    private fun custom(text: String): List<Step>? =
        prefs.commands().firstOrNull { Text.normalize(it.phrase) == text }?.steps

    /** تنفيذ مبكر من النتائج الجزئية: أمر ثابت مطابق تماماً وليس بداية لأمر أطول. */
    fun matchPartial(heard: String): List<Step>? {
        val text = strip(heard) ?: return null
        val longer = prefs.commands().any {
            val p = Text.normalize(it.phrase)
            p != text && p.startsWith(text)
        }
        val steps = if (longer) null else custom(text)
        if (steps != null) armedUntil = 0L
        return steps
    }

    fun match(heard: String): List<Step>? {
        val text = strip(heard) ?: return null
        if (text.isEmpty()) {
            armedUntil = SystemClock.elapsedRealtime() + 6000
            return emptyList()
        }
        armedUntil = 0L
        custom(text)?.let { return it }

        for ((prefix, type) in prefixes) {
            if (text.startsWith(prefix)) {
                // نأخذ القيمة من النص الأصلي حتى لا تتغير الحروف عند الكتابة
                val skipWords = prefix.trim().split(" ").size
                val words = heard.trim().split(Regex("\\s+"))
                val commandWords = text.split(" ").size
                val value = words.takeLast(commandWords - skipWords).joinToString(" ")
                return listOf(Step(type, value))
            }
        }
        return null
    }
}
