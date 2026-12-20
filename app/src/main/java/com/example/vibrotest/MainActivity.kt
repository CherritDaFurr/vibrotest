package com.example.vibrotest

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.widget.*

class MainActivity : Activity() {
    private lateinit var vib: Vibrator
    private lateinit var info: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        info = TextView(this).apply { textSize = 14f }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 40)
        }
        root.addView(info)
        root.addView(btn("1. Диагностика") { diagnose() })
        root.addView(btn("2. CLICK") { prim(Composition.PRIMITIVE_CLICK) })
        root.addView(btn("3. TICK") { prim(Composition.PRIMITIVE_TICK) })
        root.addView(btn("4. LOW_TICK") { prim(Composition.PRIMITIVE_LOW_TICK) })
        root.addView(btn("5. THUD") { prim(Composition.PRIMITIVE_THUD) })
        root.addView(btn("6. Амплитуда 50 и 255") { amp() })
        root.addView(btn("7. V8 1200 об/мин") { v8(1200) })
        root.addView(btn("8. V8 3000 об/мин") { v8(3000) })
        setContentView(ScrollView(this).apply { addView(root) })
        diagnose()
    }

    private fun btn(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private fun diagnose() {
        val sb = StringBuilder()
        sb.append("Android ${Build.VERSION.RELEASE}, ${Build.MODEL}\n")
        sb.append("Вибромотор: ${vib.hasVibrator()}\n")
        sb.append("Амплитуда 0–255: ${vib.hasAmplitudeControl()}\n")
        val ids = intArrayOf(
            Composition.PRIMITIVE_CLICK, Composition.PRIMITIVE_TICK,
            Composition.PRIMITIVE_LOW_TICK, Composition.PRIMITIVE_THUD
        )
        val names = listOf("CLICK", "TICK", "LOW_TICK", "THUD")
        val ok = vib.arePrimitivesSupported(*ids)
        names.forEachIndexed { i, n -> sb.append("Примитив $n: ${ok[i]}\n") }
        val freq = try { Vibrator::class.java.getMethod("hasFrequencyControl").invoke(vib) as Boolean } catch (e: Exception) { false }
        sb.append("Управление частотой: $freq\n")
        info.text = sb.toString()
    }

    private fun prim(id: Int) {
        if (vib.areAllPrimitivesSupported(id)) {
            vib.vibrate(VibrationEffect.startComposition().addPrimitive(id, 1f).compose())
        } else {
            info.text = "Этот примитив не поддерживается"
        }
    }

    private fun amp() {
        if (!vib.hasAmplitudeControl()) { info.text = "Амплитуды нет"; return }
        vib.vibrate(VibrationEffect.createWaveform(
            longArrayOf(0, 120, 300, 120, 300, 120, 300, 120),
            intArrayOf(0, 50, 0, 255, 0, 50, 0, 255), -1))
    }

    private fun v8(rpm: Int) {
        if (!vib.hasAmplitudeControl()) { info.text = "Амплитуды нет"; return }
        val period = 15000L / rpm
        val on = 5L
        val times = ArrayList<Long>()
        val amps = ArrayList<Int>()
        var total = 0L
        var i = 0
        while (total < 3000) {
            times.add(on); amps.add(if (i % 2 == 0) 255 else 120)
            times.add(period - on); amps.add(0)
            total += period; i++
        }
        vib.vibrate(VibrationEffect.createWaveform(times.toLongArray(), amps.toIntArray(), -1))
    }
}
