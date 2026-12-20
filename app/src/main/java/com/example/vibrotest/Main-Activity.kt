package com.example.vibrotest

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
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
    private lateinit var mainView: ScrollView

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
        root.addView(btn("V8 симулятор (газ, обороты)") { openSim() })
        root.addView(btn("Стоп") { vib.cancel() })
        root.addView(btn("Удалить загруженные паки") { clearPacks() })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        mainView = ScrollView(this).apply { addView(root) }
        setContentView(mainView)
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

    /* ---------- V8 simulator ---------- */
    private val handler = Handler(Looper.getMainLooper())
    private var inSim = false
    private var simState = 0
    private var rpm = 0.0
    private var thr = 0.0
    private var cut = 0.0
    private var crankT = 0.0
    private var crankAng = 0.0
    private var lastStep = 0
    private var cylN = 0
    private var lastNs = 0L
    private var slowIdx = 1
    private val slows = doubleArrayOf(0.0625, 0.125, 0.25, 1.0)
    private val slowNames = arrayOf("1/16", "1/8", "1/4", "1×")
    private var lope = true
    private var pulseIdx = 1
    private val pulses = longArrayOf(4, 6, 8, 12)
    private val FO = intArrayOf(1, 8, 4, 3, 6, 5, 7, 2)
    private val IDLE = 850.0
    private val LIM = 6800.0
    private lateinit var engView: EngineView

    private fun openSim() {
        val dp = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101114.toInt())
            setPadding(20, 40, 20, 20)
        }
        engView = EngineView(this)
        col.addView(engView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (300 * dp).toInt()))

        val startBtn = Button(this).apply { text = "Запуск"; isAllCaps = false }
        startBtn.setOnClickListener {
            if (simState == 0) { simState = 1; crankT = 0.9; startBtn.text = "Стоп" }
            else { simState = 0; thr = 0.0; startBtn.text = "Запуск" }
        }
        val gas = Button(this).apply {
            text = "ГАЗ"
            textSize = 26f
            setBackgroundColor(0xFFE8461E.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { thr = 1.0; v.parent.requestDisallowInterceptTouchEvent(true) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> thr = 0.0
                }
                true
            }
        }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(startBtn, LinearLayout.LayoutParams(0, (150 * dp).toInt(), 1f))
        row1.addView(gas, LinearLayout.LayoutParams(0, (150 * dp).toInt(), 2f))
        col.addView(row1)

        val slowBtn = Button(this).apply { isAllCaps = false; textSize = 12f }
        val lopeBtn = Button(this).apply { isAllCaps = false; textSize = 12f }
        val pulseBtn = Button(this).apply { isAllCaps = false; textSize = 12f }
        fun labels() {
            slowBtn.text = "Замедление ${slowNames[slowIdx]}"
            lopeBtn.text = "Рокот: " + (if (lope) "да" else "нет")
            pulseBtn.text = "Тычок ${pulses[pulseIdx]} мс"
        }
        slowBtn.setOnClickListener { slowIdx = (slowIdx + 1) % slows.size; labels() }
        lopeBtn.setOnClickListener { lope = !lope; labels() }
        pulseBtn.setOnClickListener { pulseIdx = (pulseIdx + 1) % pulses.size; labels() }
        labels()
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(slowBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row2.addView(lopeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row2.addView(pulseBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(row2)
        col.addView(Button(this).apply {
            text = "Назад"
            isAllCaps = false
            setOnClickListener { closeSim() }
        })

        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF101114.toInt()); addView(col) })
        inSim = true
        simState = 0; rpm = 0.0; thr = 0.0; cut = 0.0; crankAng = 0.0; lastStep = 0; cylN = 0
        lastNs = System.nanoTime()
        handler.post(frame)
        chunk(1)
    }

    private fun closeSim() {
        inSim = false
        handler.removeCallbacksAndMessages(null)
        vib.cancel()
        rpm = 0.0; thr = 0.0
        setContentView(mainView)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (inSim) closeSim() else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        if (inSim) closeSim()
    }

    private val frame = object : Runnable {
        override fun run() {
            if (!inSim) return
            step()
            handler.postDelayed(this, 16)
        }
    }

    private fun step() {
        val now = System.nanoTime()
        val dt = minOf(0.05, (now - lastNs) / 1e9)
        lastNs = now
        when (simState) {
            1 -> {
                rpm = 210 + Math.random() * 50
                crankT -= dt
                if (crankT <= 0) { simState = 2; rpm = 1400.0 }
            }
            2 -> {
                if (cut > 0) { cut -= dt; rpm -= 2800 * dt }
                else {
                    if (thr > 0) rpm += (1 - rpm / 7600) * thr * 4200 * dt
                    rpm -= (rpm - IDLE) * (if (thr > 0) 0.4 else 1.7) * dt
                    if (thr == 0.0 && rpm < IDLE) rpm += (IDLE - rpm) * 4 * dt
                    if (rpm >= LIM) cut = 0.14
                }
            }
            else -> {
                rpm -= rpm * 3 * dt + 500 * dt
                if (rpm < 40) rpm = 0.0
            }
        }
        if (rpm > 40) {
            crankAng += rpm * 6 * slows[slowIdx] * dt
            val st = (crankAng / 90).toInt()
            while (lastStep < st) {
                lastStep++
                if (cut <= 0 || simState != 2) engView.fire(FO[lastStep % 8])
            }
        }
        engView.rpm = rpm
        engView.decay(dt)
        engView.invalidate()
    }

    /* каждое зажигание = один тычок с силой, зависящей от газа */
    private fun chunk(lead: Long) {
        if (!inSim) return
        if (rpm < 60) {
            vib.cancel()
            handler.postDelayed({ chunk(1) }, 90)
            return
        }
        val acc = doubleArrayOf(1.0, 0.5, 0.8, 0.5, 1.0, 0.5, 0.8, 0.5)
        val on = pulses[pulseIdx]
        val t = ArrayList<Long>()
        val a = ArrayList<Int>()
        val l0 = maxOf(1L, lead)
        t.add(l0); a.add(0)
        var total = l0.toDouble()
        while (total < 150 && t.size < 190) {
            val per = maxOf(on + 3.0, 1000.0 / (rpm / 60.0 * 4 * slows[slowIdx]))
            if (cut > 0) { t.add(Math.round(per)); a.add(0); total += per; cylN++; continue }
            val base = 70 + thr * 185
            val amp = Math.round(base * (if (lope) acc[cylN % 8] else 1.0) * gain()).toInt().coerceIn(1, 255)
            val off = maxOf(2L, Math.round(per - on))
            t.add(on); a.add(amp)
            t.add(off); a.add(0)
            total += on + off
            cylN++
        }
        vib.vibrate(VibrationEffect.createWaveform(t.toLongArray(), a.toIntArray(), -1))
        val m = minOf(10L, t.last())
        handler.postDelayed({ chunk(m) }, maxOf(20L, Math.round(total) - m))
    }

    inner class EngineView(c: Context) : View(c) {
        var rpm = 0.0
        private val glow = DoubleArray(9)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        fun fire(n: Int) { glow[n] = 1.0 }
        fun decay(dt: Double) {
            val k = Math.exp(-dt * (if (slows[slowIdx] < 0.2) 7 else 14))
            for (i in glow.indices) glow[i] *= k
        }

        private fun lerp(a: Int, b: Int, f: Double): Int {
            fun ch(sh: Int) = (((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * f).toInt()
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        override fun onDraw(cv: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            cv.drawColor(0xFF101114.toInt())
            val cx = w / 2
            val cy = h * 0.40f
            val r = minOf(w * 0.42f, h * 0.34f)
            val rect = RectF(cx - r, cy - r, cx + r, cy + r)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 14f
            p.strokeCap = Paint.Cap.ROUND
            p.color = 0xFF3A3D48.toInt()
            cv.drawArc(rect, 150f, 195f, false, p)
            p.color = 0xFFFF5A2C.toInt()
            cv.drawArc(rect, 345f, 45f, false, p)
            p.strokeWidth = 3f
            p.color = 0xFF9A9CA6.toInt()
            p.textAlign = Paint.Align.CENTER
            for (i in 0..8) {
                val th = Math.toRadians(210.0 - 30.0 * i)
                val c0 = Math.cos(th).toFloat()
                val s0 = Math.sin(th).toFloat()
                p.style = Paint.Style.STROKE
                cv.drawLine(cx + (r - 26) * c0, cy - (r - 26) * s0, cx + (r - 12) * c0, cy - (r - 12) * s0, p)
                p.style = Paint.Style.FILL
                p.textSize = 32f
                cv.drawText("$i", cx + (r - 54) * c0, cy - (r - 54) * s0 + 11, p)
            }
            val th = Math.toRadians(210.0 - 240.0 * minOf(rpm, 8000.0) / 8000.0)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 8f
            p.color = 0xFFFFC24D.toInt()
            cv.drawLine(cx, cy, cx + (r - 34) * Math.cos(th).toFloat(), cy - (r - 34) * Math.sin(th).toFloat(), p)
            p.style = Paint.Style.FILL
            cv.drawCircle(cx, cy, 16f, p)
            p.color = 0xFFEEEEF0.toInt()
            p.isFakeBoldText = true
            p.textSize = 84f
            cv.drawText("${(Math.round(rpm / 10) * 10)}", cx, cy + r * 0.80f, p)
            p.isFakeBoldText = false
            p.textSize = 28f
            p.color = 0xFF9A9CA6.toInt()
            cv.drawText("об/мин", cx, cy + r * 0.80f + 36, p)

            val pad = 14f
            val bw = (w - 5 * pad) / 4
            val bh = h * 0.07f
            val rows = arrayOf(intArrayOf(1, 3, 5, 7), intArrayOf(2, 4, 6, 8))
            for (ri in 0..1) {
                for (ci in 0..3) {
                    val n = rows[ri][ci]
                    val x = pad + ci * (bw + pad)
                    val y = h * 0.82f + ri * (bh + 10)
                    p.color = lerp(0xFF24262C.toInt(), 0xFFFFC24D.toInt(), glow[n])
                    cv.drawRoundRect(x, y, x + bw, y + bh, 12f, 12f, p)
                    p.color = 0xFFEEEEF0.toInt()
                    p.textSize = 30f
                    cv.drawText("$n", x + bw / 2, y + bh / 2 + 10, p)
                }
            }
        }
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
