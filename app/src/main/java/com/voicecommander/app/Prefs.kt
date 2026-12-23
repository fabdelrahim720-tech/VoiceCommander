package com.voicecommander.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Prefs(context: Context) {
    val store: SharedPreferences =
        context.applicationContext.getSharedPreferences("voice_commander", Context.MODE_PRIVATE)

    var wakeEnabled: Boolean
        get() = store.getBoolean("wake_enabled", false)
        set(v) = store.edit().putBoolean("wake_enabled", v).apply()

    var wakeWord: String
        get() = store.getString("wake_word", "يا هاتفي") ?: "يا هاتفي"
        set(v) = store.edit().putString("wake_word", v).apply()

    var preferOffline: Boolean
        get() = store.getBoolean("offline", false)
        set(v) = store.edit().putBoolean("offline", v).apply()

    var language: String
        get() = store.getString("language", "ar-SA") ?: "ar-SA"
        set(v) = store.edit().putString("language", v).apply()

    fun commands(): List<Command> {
        val json = store.getString("commands", null) ?: return defaults()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                val steps = item.getJSONArray("steps")
                Command(item.getString("phrase"), (0 until steps.length()).map { j ->
                    val s = steps.getJSONObject(j)
                    Step(ActionType.valueOf(s.getString("type")), s.optString("value"))
                })
            }
        } catch (e: Exception) {
            defaults()
        }
    }

    fun saveCommands(list: List<Command>) {
        val array = JSONArray()
        list.forEach { command ->
            val steps = JSONArray()
            command.steps.forEach {
                steps.put(JSONObject().put("type", it.type.name).put("value", it.value))
            }
            array.put(JSONObject().put("phrase", command.phrase).put("steps", steps))
        }
        store.edit().putString("commands", array.toString()).apply()
    }

    private fun defaults(): List<Command> {
        fun cmd(phrase: String, type: ActionType) = Command(phrase, listOf(Step(type)))
        return listOf(
            cmd("ارجع", ActionType.BACK),
            cmd("الرئيسية", ActionType.HOME),
            cmd("الاشعارات", ActionType.NOTIFICATIONS),
            cmd("اطلع", ActionType.SWIPE_UP),
            cmd("انزل", ActionType.SWIPE_DOWN),
            cmd("يمين", ActionType.SWIPE_RIGHT),
            cmd("يسار", ActionType.SWIPE_LEFT),
            cmd("توقف", ActionType.STOP)
        )
    }

    fun log(heard: String, result: String, millis: Long) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "$time | $heard ← $result | ${millis}ms"
        val lines = (listOf(line) + readLog().lines()).filter { it.isNotBlank() }.take(30)
        store.edit().putString("log", lines.joinToString("\n")).apply()
    }

    fun readLog(): String = store.getString("log", "") ?: ""

    fun clearLog() = store.edit().remove("log").apply()
}
