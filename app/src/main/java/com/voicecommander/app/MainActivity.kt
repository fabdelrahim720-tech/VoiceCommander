package com.voicecommander.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

@SuppressLint("UseSwitchCompatOrMaterialCode")
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val steps = mutableListOf<Step>()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "log" || key == null) runOnUiThread { showLog() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        setupPermissions()
        setupListening()
        setupEditor()
        showCommands()
    }

    override fun onResume() {
        super.onResume()
        prefs.store.registerOnSharedPreferenceChangeListener(listener)
        refresh()
        showLog()
    }

    override fun onPause() {
        prefs.store.unregisterOnSharedPreferenceChangeListener(listener)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refresh()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        refresh()
    }

    private fun button(id: Int, action: () -> Unit) =
        findViewById<Button>(id).setOnClickListener { action() }

    private fun packageUri() = Uri.parse("package:$packageName")

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun granted(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun hasNotifications() =
        Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)

    private fun hasAccessibility(): Boolean {
        val me = ComponentName(this, ScreenActionService::class.java)
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun setupPermissions() {
        button(R.id.btnMic) {
            if (granted(Manifest.permission.RECORD_AUDIO) ||
                prefs.store.getBoolean("asked_mic", false) &&
                !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            ) {
                openAppInfo()
            } else {
                prefs.store.edit().putBoolean("asked_mic", true).apply()
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }
        }
        button(R.id.btnNotif) {
            if (!hasNotifications() && Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            } else {
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        button(R.id.btnAccessibility) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button(R.id.btnOverlay) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri()))
        }
        button(R.id.btnBattery) { requestBattery() }
        button(R.id.btnAppInfo) { openAppInfo() }
    }

    private fun openAppInfo() =
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))

    @SuppressLint("BatteryLife")
    private fun requestBattery() {
        val ignored = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        open(
            if (ignored) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri())
        )
    }

    private fun status(id: Int, name: String, ok: Boolean) {
        findViewById<Button>(id).text = if (ok) "✅ $name" else "❌ $name (اضغط للتفعيل)"
    }

    private fun refresh() {
        status(R.id.btnMic, "الميكروفون", granted(Manifest.permission.RECORD_AUDIO))
        status(R.id.btnNotif, "الإشعارات", hasNotifications())
        status(R.id.btnAccessibility, "إمكانية الوصول", hasAccessibility())
        status(R.id.btnOverlay, "الظهور فوق التطبيقات", Settings.canDrawOverlays(this))
        status(R.id.btnBattery, "استثناء البطارية",
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
        findViewById<Button>(R.id.btnService).text =
            if (VoiceControlService.running) "⏹ إيقاف الاستماع" else "▶ بدء الاستماع"
    }

    private fun setupListening() {
        val wake = findViewById<Switch>(R.id.swWake)
        val offline = findViewById<Switch>(R.id.swOffline)
        val word = findViewById<EditText>(R.id.etWake)
        val language = findViewById<EditText>(R.id.etLang)
        wake.isChecked = prefs.wakeEnabled
        offline.isChecked = prefs.preferOffline
        word.setText(prefs.wakeWord)
        language.setText(prefs.language)
        wake.setOnCheckedChangeListener { _, on -> prefs.wakeEnabled = on }
        offline.setOnCheckedChangeListener { _, on -> prefs.preferOffline = on }

        button(R.id.btnSaveSettings) {
            prefs.wakeWord = word.text.toString().trim()
            prefs.language = language.text.toString().trim().ifEmpty { "ar-SA" }
            toast("تم الحفظ")
        }

        button(R.id.btnService) {
            val intent = Intent(this, VoiceControlService::class.java)
            if (VoiceControlService.running) {
                stopService(intent)
            } else if (!granted(Manifest.permission.RECORD_AUDIO)) {
                toast("فعّل إذن الميكروفون أولاً")
            } else {
                startForegroundService(intent)
            }
            findViewById<View>(R.id.btnService).postDelayed({ refresh() }, 300)
        }
        button(R.id.btnClearLog) { prefs.clearLog() }
    }

    private fun setupEditor() {
        val spinner = findViewById<Spinner>(R.id.spType)
        val value = findViewById<EditText>(R.id.etValue)
        val phrase = findViewById<EditText>(R.id.etPhrase)
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            ActionType.values().map { it.label }
        )
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                value.visibility =
                    if (ActionType.values()[position].needsValue) View.VISIBLE else View.GONE
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        fun currentStep(): Step? {
            val type = ActionType.values()[spinner.selectedItemPosition]
            val text = if (type.needsValue) value.text.toString().trim() else ""
            if (type.needsValue && text.isEmpty()) {
                toast("أدخل القيمة")
                return null
            }
            return Step(type, text)
        }

        button(R.id.btnAddStep) {
            currentStep()?.let {
                steps.add(it)
                value.text.clear()
                showSteps()
            }
        }
        button(R.id.btnClearSteps) {
            steps.clear()
            showSteps()
        }
        button(R.id.btnSave) {
            val spoken = phrase.text.toString().trim()
            if (spoken.isEmpty()) {
                toast("أدخل العبارة")
                return@button
            }
            // دون خطوات مضافة نحفظ الإجراء المختار مباشرة
            val actions = steps.toList().ifEmpty { listOfNotNull(currentStep()) }
            if (actions.isEmpty()) return@button
            val others = prefs.commands().filter { Text.normalize(it.phrase) != Text.normalize(spoken) }
            prefs.saveCommands(others + Command(spoken, actions))
            steps.clear()
            phrase.text.clear()
            value.text.clear()
            showSteps()
            showCommands()
            toast("تم حفظ الأمر")
        }
    }

    private fun showSteps() {
        findViewById<TextView>(R.id.tvSteps).text =
            steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
    }

    private fun showCommands() {
        val list = findViewById<LinearLayout>(R.id.listCommands)
        list.removeAllViews()
        prefs.commands().forEach { command ->
            val row = TextView(this)
            row.text = "• ${command.phrase} ← ${command.steps.joinToString(" ثم ")}"
            row.textSize = 16f
            row.setPadding(8, 24, 8, 24)
            row.setOnClickListener {
                AlertDialog.Builder(this)
                    .setMessage("حذف الأمر «${command.phrase}»؟")
                    .setPositiveButton("حذف") { _, _ ->
                        prefs.saveCommands(prefs.commands() - command)
                        showCommands()
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            list.addView(row)
        }
    }

    private fun showLog() {
        findViewById<TextView>(R.id.tvLog).text = prefs.readLog().ifEmpty { "لا توجد أوامر بعد" }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
