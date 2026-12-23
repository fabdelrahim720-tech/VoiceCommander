package com.voicecommander.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ScreenActionService : AccessibilityService() {

    companion object {
        @Volatile var instance: ScreenActionService? = null
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private var run = 0

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        instance = null
        super.onDestroy()
    }

    /** ينفذ الخطوات بالتسلسل، وأي أمر جديد يلغي التسلسل السابق. */
    fun execute(steps: List<Step>, done: (String) -> Unit) {
        run++
        handler.removeCallbacksAndMessages(null)
        next(run, steps, 0, done)
    }

    private fun next(id: Int, steps: List<Step>, index: Int, done: (String) -> Unit) {
        if (id != run) return
        if (index >= steps.size) {
            done("تم")
            return
        }
        val step = steps[index]
        val advance = { delay: Long ->
            if (index == steps.lastIndex) done("تم")
            else handler.postDelayed({ next(id, steps, index + 1, done) }, delay)
            Unit
        }
        val fail = { done("فشل عند: $step") }

        when (step.type) {
            ActionType.WAIT -> advance(step.value.toLongOrNull()?.coerceIn(0, 60000) ?: 1000)
            // مهلة إضافية بعد فتح التطبيق حتى تظهر شاشته
            ActionType.OPEN -> if (openApp(step.value)) advance(1200) else fail()
            ActionType.TAP -> tap(id, step.value, 10) { if (it) advance(500) else fail() }
            ActionType.TYPE -> if (type(step.value)) advance(300) else fail()
            ActionType.SWIPE_UP -> swipe(0.5f, 0.75f, 0.5f, 0.25f) { if (it) advance(300) else fail() }
            ActionType.SWIPE_DOWN -> swipe(0.5f, 0.3f, 0.5f, 0.75f) { if (it) advance(300) else fail() }
            ActionType.SWIPE_LEFT -> swipe(0.85f, 0.5f, 0.15f, 0.5f) { if (it) advance(300) else fail() }
            ActionType.SWIPE_RIGHT -> swipe(0.15f, 0.5f, 0.85f, 0.5f) { if (it) advance(300) else fail() }
            ActionType.BACK -> global(GLOBAL_ACTION_BACK, advance, fail)
            ActionType.HOME -> global(GLOBAL_ACTION_HOME, advance, fail)
            ActionType.NOTIFICATIONS -> global(GLOBAL_ACTION_NOTIFICATIONS, advance, fail)
            ActionType.STOP -> done("أوقفت التسلسل")
        }
    }

    private fun global(action: Int, advance: (Long) -> Unit, fail: () -> Unit) {
        if (performGlobalAction(action)) advance(500) else fail()
    }

    /** يقبل اسم الحزمة أو اسم التطبيق كما يظهر في قائمة التطبيقات. */
    private fun openApp(nameOrPackage: String): Boolean {
        val pm = packageManager
        var intent = pm.getLaunchIntentForPackage(nameOrPackage.trim())
        if (intent == null) {
            val wanted = Text.normalize(nameOrPackage)
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
                .map { Text.normalize(it.loadLabel(pm).toString()) to it.activityInfo.packageName }
            val found = apps.firstOrNull { it.first == wanted }
                ?: apps.firstOrNull { wanted.isNotEmpty() && it.first.contains(wanted) }
            intent = found?.let { pm.getLaunchIntentForPackage(it.second) }
        }
        if (intent == null) return false
        return try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun roots(): List<AccessibilityNodeInfo> {
        val all = windows.mapNotNull { it.root }
        return all.ifEmpty { listOfNotNull(rootInActiveWindow) }
    }

    private fun find(
        node: AccessibilityNodeInfo,
        test: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && test(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            find(child, test)?.let { return it }
        }
        return null
    }

    private fun findByText(label: String): AccessibilityNodeInfo? {
        val wanted = Text.normalize(label)
        if (wanted.isEmpty()) return null
        fun texts(n: AccessibilityNodeInfo) =
            listOfNotNull(n.text, n.contentDescription).map { Text.normalize(it.toString()) }
        val all = roots()
        // التطابق التام أولاً ثم الجزئي
        return all.firstNotNullOfOrNull { r -> find(r) { wanted in texts(it) } }
            ?: all.firstNotNullOfOrNull { r -> find(r) { n -> texts(n).any { it.contains(wanted) } } }
    }

    private fun tap(id: Int, label: String, attempts: Int, done: (Boolean) -> Unit) {
        if (id != run) return
        val node = findByText(label)
        if (node == null) {
            if (attempts > 1) handler.postDelayed({ tap(id, label, attempts - 1, done) }, 300)
            else done(false)
            return
        }
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            done(true)
            return
        }
        val box = Rect()
        node.getBoundsInScreen(box)
        val path = Path().apply { moveTo(box.exactCenterX(), box.exactCenterY()) }
        gesture(path, 60, done)
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, done: (Boolean) -> Unit) {
        val screen = resources.displayMetrics
        val path = Path().apply {
            moveTo(screen.widthPixels * x1, screen.heightPixels * y1)
            lineTo(screen.widthPixels * x2, screen.heightPixels * y2)
        }
        gesture(path, 250, done)
    }

    private fun gesture(path: Path, duration: Long, done: (Boolean) -> Unit) {
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        val accepted = dispatchGesture(description, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = done(true)
            override fun onCancelled(gestureDescription: GestureDescription?) = done(false)
        }, handler)
        if (!accepted) done(false)
    }

    private fun type(value: String): Boolean {
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: roots().firstNotNullOfOrNull { r -> find(r) { it.isEditable } }
            ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}
