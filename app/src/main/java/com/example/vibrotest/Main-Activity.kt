package com.example.vibrotest

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

class MainActivity : Activity() {
    private lateinit var vib: Vibrator
    private lateinit var info: TextView
    private lateinit var list: LinearLayout
    private lateinit var gainBar: SeekBar
    private lateinit var strBar: SeekBar
    private val REQ = 77

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        val prefs = getSharedPreferences("s", 0)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 40)
        }
        info = TextView(this).apply { textSize = 14f }
        root.addView(info)

        val gainTx = TextView(this)
        val strTx = TextView(this)
        gainBar = SeekBar(this).apply { max = 200; progress = prefs.getInt("gain", 100) }
        strBar = SeekBar(this).apply { max = 375; progress = prefs.getInt("str", 75) }
        fun upd() {
            gainTx.text = "Сила: ${gainBar.progress}%"
            strTx.text = "Растяжение времени: ×${(strBar.progress + 25) / 100.0}"
            prefs.edit().putInt("gain", gainBar.progress).putInt("str", strBar.progress).apply()
        }
        val lis = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { upd() }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        gainBar.setOnSeekBarChangeListener(lis)
        strBar.setOnSeekBarChangeListener(lis)
        root.addView(gainTx); root.addView(gainBar)
        root.addView(strTx); root.addView(strBar)

        root.addView(btn("Загрузить архив (.zip) или .json") { pick() })
        root.addView(btn("Стоп") { vib.cancel() })
        root.addView(btn("Удалить загруженные паки") { clearPacks() })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(ScrollView(this).apply { addView(root) })
        upd()
        rebuild()
        say("Готово. Загрузите архив с пресетами.")
    }

    /* ---------- UI helpers ---------- */
    private fun btn(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun title(t: String) = TextView(this).apply {
        text = t
        textSize = 17f
        setPadding(0, 40, 0, 8)
    }

    private fun say(msg: String) {
        info.text = "Android ${Build.VERSION.RELEASE}, ${Build.MODEL}, амплитуда: ${vib.hasAmplitudeControl()}\n$msg"
    }

    private fun gain() = gainBar.progress / 100.0
    private fun stretch() = (strBar.progress + 25) / 100.0

    /* ---------- packs ---------- */
    private fun packsDir(): File = File(filesDir, "packs").apply { mkdirs() }

    private fun rebuild() {
        list.removeAllViews()
        try { addPack(JSONObject(BUILTIN)) } catch (e: Exception) { say("Ошибка встроенного пака: ${e.message}") }
        packsDir().listFiles()?.sortedBy { it.name }?.forEach { f ->
            try { addPack(JSONObject(f.readText())) } catch (e: Exception) { }
        }
    }

    private fun addPack(o: JSONObject) {
        list.addView(title(o.optString("pack", "Без названия")))
        val arr = o.optJSONArray("presets") ?: return
        for (i in 0 until arr.length()) {
            val p = arr.getJSONObject(i)
            list.addView(btn(p.optString("name", "?")) { play(p) })
            val d = p.optString("desc", "")
            if (d.isNotEmpty()) list.addView(TextView(this).apply { text = d; textSize = 12f })
        }
    }

    private fun clearPacks() {
        packsDir().listFiles()?.forEach { it.delete() }
        rebuild()
        say("Загруженные паки удалены.")
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(i, REQ)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != REQ || res != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
        var n = 0
        var err = ""
        for (u in uris) {
            try { n += importUri(u) } catch (e: Exception) { err += "\n${e.message}" }
        }
        rebuild()
        say("Загружено паков: $n$err")
    }

    private fun importUri(u: Uri): Int {
        val bytes = contentResolver.openInputStream(u)?.use { it.readBytes() } ?: return 0
        var count = 0
        if (bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    if (!e.isDirectory && e.name.endsWith(".json", true)) {
                        val eb = zis.readBytes()
                        if (eb.size < 2_000_000 && savePack(String(eb, Charsets.UTF_8))) count++
                    }
                    e = zis.nextEntry
                }
            }
        } else if (savePack(String(bytes, Charsets.UTF_8))) count++
        return count
    }

    private fun savePack(text: String): Boolean {
        return try {
            val o = JSONObject(text.trimStart('\uFEFF'))
            if (o.optJSONArray("presets") == null) return false
            val name = o.optString("pack", "pack").replace(Regex("[^A-Za-z0-9А-Яа-я_-]"), "_")
            File(packsDir(), "$name.json").writeText(o.toString())
            o.optJSONObject("settings")?.let { st ->
                val g = st.optDouble("gain", -1.0)
                if (g >= 0) gainBar.progress = (g * 100).toInt().coerceIn(0, 200)
                val s = st.optDouble("stretch", -1.0)
                if (s >= 0) strBar.progress = (s * 100 - 25).toInt().coerceIn(0, 375)
            }
            true
        } catch (e: Exception) { false }
    }

    /* ---------- playback ---------- */
    private fun play(p: JSONObject) {
        try {
            when (p.optString("type")) {
                "wave" -> wave(
                    jl(p.getJSONArray("timings")),
                    p.optJSONArray("amplitudes")?.let { ji(it) },
                    p.optInt("repeat", -1)
                )
                "predefined" -> {
                    val id = when (p.getString("effect").uppercase()) {
                        "CLICK" -> VibrationEffect.EFFECT_CLICK
                        "TICK" -> VibrationEffect.EFFECT_TICK
                        "HEAVY_CLICK" -> VibrationEffect.EFFECT_HEAVY_CLICK
                        "DOUBLE_CLICK" -> VibrationEffect.EFFECT_DOUBLE_CLICK
                        else -> throw IllegalArgumentException("неизвестный effect")
                    }
                    vib.vibrate(VibrationEffect.createPredefined(id))
                }
                "haptic" -> {
                    val flags = HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING or
                            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
                    window.decorView.performHapticFeedback(hapConst(p.opt("constant")), flags)
                }
                "engine" -> engine(p)
                "melody" -> melody(p)
                else -> say("Неизвестный тип: ${p.optString("type")}")
            }
        } catch (e: Exception) {
            say("Ошибка в пресете: ${e.message}")
        }
    }

    private fun hapConst(c: Any?): Int = when (c) {
        is Number -> c.toInt()
        is String -> when (c.uppercase()) {
            "KEYBOARD_TAP" -> HapticFeedbackConstants.KEYBOARD_TAP
            "KEYBOARD_PRESS" -> HapticFeedbackConstants.KEYBOARD_PRESS
            "KEYBOARD_RELEASE" -> HapticFeedbackConstants.KEYBOARD_RELEASE
            "VIRTUAL_KEY" -> HapticFeedbackConstants.VIRTUAL_KEY
            "VIRTUAL_KEY_RELEASE" -> HapticFeedbackConstants.VIRTUAL_KEY_RELEASE
            "CLOCK_TICK" -> HapticFeedbackConstants.CLOCK_TICK
            "CONTEXT_CLICK" -> HapticFeedbackConstants.CONTEXT_CLICK
            "LONG_PRESS" -> HapticFeedbackConstants.LONG_PRESS
            "TEXT_HANDLE_MOVE" -> HapticFeedbackConstants.TEXT_HANDLE_MOVE
            "CONFIRM" -> HapticFeedbackConstants.CONFIRM
            "REJECT" -> HapticFeedbackConstants.REJECT
            "GESTURE_START" -> HapticFeedbackConstants.GESTURE_START
            "GESTURE_END" -> HapticFeedbackConstants.GESTURE_END
            else -> throw IllegalArgumentException("неизвестная константа $c")
        }
        else -> throw IllegalArgumentException("нет поля constant")
    }

    private fun jl(a: JSONArray) = LongArray(a.length()) { a.getLong(it) }
    private fun ji(a: JSONArray) = IntArray(a.length()) { a.getInt(it) }

    private fun wave(t: LongArray, a: IntArray?, rep: Int) {
        val st = stretch()
        val g = gain()
        val tt = LongArray(t.size) { if (t[it] <= 0L) 0L else maxOf(1L, Math.round(t[it] * st)) }
        if (a != null && vib.hasAmplitudeControl()) {
            if (a.size != t.size) throw IllegalArgumentException("timings и amplitudes разной длины")
            val aa = IntArray(a.size) {
                if (a[it] < 0) -1 else if (a[it] == 0) 0 else Math.round(a[it] * g).toInt().coerceIn(1, 255)
            }
            vib.vibrate(VibrationEffect.createWaveform(tt, aa, rep))
        } else {
            vib.vibrate(VibrationEffect.createWaveform(tt, rep))
        }
    }

    private fun engine(p: JSONObject) {
        val r0 = p.optDouble("rpmFrom", 800.0)
        val r1 = p.optDouble("rpmTo", r0)
        val sec = p.optDouble("seconds", 3.0)
        val fpr = p.optDouble("firingsPerRev", 4.0)
        val on = p.optLong("pulseMs", 5)
        val slow = p.optDouble("slow", 0.125)
        val ampA = p.optInt("ampA", 255)
        val ampB = p.optInt("ampB", ampA)
        val t = ArrayList<Long>()
        val a = ArrayList<Int>()
        var el = 0.0
        var i = 0
        while (el < sec * 1000 && t.size < 6000) {
            val rpm = r0 + (r1 - r0) * (el / (sec * 1000))
            val per = maxOf(on + 3.0, 1000.0 / (rpm / 60.0 * fpr * slow))
            t.add(on); a.add(if (i % 2 == 0) ampA else ampB)
            t.add(Math.round(per - on)); a.add(0)
            el += per; i++
        }
        wave(t.toLongArray(), a.toIntArray(), -1)
    }

    private fun melody(p: JSONObject) {
        val arr = p.getJSONArray("notes")
        val on = p.optLong("pulseMs", 8)
        val amp = p.optInt("amp", 255)
        val gap = p.optLong("gapMs", 25)
        val t = ArrayList<Long>()
        val a = ArrayList<Int>()
        for (i in 0 until arr.length()) {
            val n = arr.getJSONArray(i)
            val note = n.getInt(0)
            val ms = n.getLong(1)
            if (note < 0) { t.add(ms); a.add(0); continue }
            val f = (7 + (note - 48) * 38.0 / 36).coerceIn(5.0, 50.0)
            val per = 1000.0 / f
            val cycles = maxOf(1, (ms / per).toInt())
            for (c in 0 until cycles) {
                t.add(on); a.add(amp)
                t.add(maxOf(2L, Math.round(per - on))); a.add(0)
            }
            t.add(gap); a.add(0)
        }
        wave(t.toLongArray(), a.toIntArray(), -1)
    }

    companion object {
        const val BUILTIN = """{"pack":"Встроенные","presets":[
{"name":"Сила: 30 / 80 / 160 / 255","desc":"Четыре тычка по 25 мс с разной силой","type":"wave","timings":[25,300,25,300,25,300,25,300],"amplitudes":[30,0,80,0,160,0,255,0]},
{"name":"Плавный гул","desc":"Сила растёт и падает","type":"wave","timings":[80,80,80,80,80,80,80,80,80,80,80,80],"amplitudes":[20,50,90,130,170,255,255,170,130,90,50,20]},
{"name":"EFFECT_CLICK","type":"predefined","effect":"CLICK"},
{"name":"EFFECT_TICK","type":"predefined","effect":"TICK"},
{"name":"EFFECT_HEAVY_CLICK","type":"predefined","effect":"HEAVY_CLICK"},
{"name":"EFFECT_DOUBLE_CLICK","type":"predefined","effect":"DOUBLE_CLICK"},
{"name":"KEYBOARD_TAP","type":"haptic","constant":"KEYBOARD_TAP"},
{"name":"VIRTUAL_KEY","type":"haptic","constant":"VIRTUAL_KEY"},
{"name":"CLOCK_TICK","type":"haptic","constant":"CLOCK_TICK"},
{"name":"CONTEXT_CLICK","type":"haptic","constant":"CONTEXT_CLICK"},
{"name":"TEXT_HANDLE_MOVE","type":"haptic","constant":"TEXT_HANDLE_MOVE"},
{"name":"LONG_PRESS","type":"haptic","constant":"LONG_PRESS"},
{"name":"V8 разгон 850 → 6000","type":"engine","rpmFrom":850,"rpmTo":6000,"seconds":4,"ampA":255,"ampB":120}
]}"""
    }
}
