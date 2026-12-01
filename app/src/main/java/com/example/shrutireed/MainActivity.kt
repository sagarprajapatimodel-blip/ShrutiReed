package com.example.shrutireed

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ShrutiReedScreen(applicationContext) } }
    }
}

// ---------------------------------------------------------------------------
// Note data. Position 0 = Sa (C), 12 notes per octave.
// ---------------------------------------------------------------------------
private val noteNames = listOf("Sa", "Komal Re", "Shuddh Re", "Komal Ga", "Shuddh Ga",
    "Shuddh Ma", "Tivra Ma", "Pa", "Komal Dha", "Shuddh Dha", "Komal Ni", "Shuddh Ni")
private val noteShort = listOf("S", "r", "R", "g", "G", "m", "M", "P", "d", "D", "n", "N")
private val westNames = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
private val isBlackPos = listOf(false, true, false, true, false, false, true, false, true, false, true, false)

// Ratios from the 22 Shruti frequency table (Sa = 1/1, Pa = 3/2).
private val firstRatios = listOf(1.0, 256.0 / 243, 10.0 / 9, 32.0 / 27, 5.0 / 4, 4.0 / 3,
    45.0 / 32, 3.0 / 2, 128.0 / 81, 5.0 / 3, 16.0 / 9, 15.0 / 8)
private val secondRatios = listOf(1.0, 16.0 / 15, 9.0 / 8, 6.0 / 5, 81.0 / 64, 27.0 / 20,
    729.0 / 512, 3.0 / 2, 8.0 / 5, 27.0 / 16, 9.0 / 5, 243.0 / 128)

// Keys C1 ... C8 = 7 full octaves + the final C8 = 85 keys.
private const val KEY_COUNT = 85

private val whiteBefore: List<Int> = run {
    var count = 0
    (0 until KEY_COUNT).map { k ->
        val before = count
        if (!isBlackPos[k % 12]) count++
        before
    }
}
private val totalWhites: Int = (0 until KEY_COUNT).count { !isBlackPos[it % 12] }

private enum class TuningMode(val title: String) {
    FIRST("All Shruti 1st"),
    SECOND("All Shruti 2nd"),
    MANUAL("Manual Arrangement")
}

private data class SavedProfile(val name: String, val values: List<Double>, val choices: List<String>)

// ---------------------------------------------------------------------------
// Polyphonic reed-like synth: any number of keys can sound together.
// ---------------------------------------------------------------------------
private class Voice(val id: Int, f: Double) {
    @Volatile var freq: Double = f
    @Volatile var held: Boolean = true
    var phase: Double = 0.0
    var gain: Double = 0.0
}

private class ReedEngine {
    private val lock = Any()
    private val voices = ArrayList<Voice>()
    private var alive = false
    private val weights = doubleArrayOf(1.0, .62, .34, .20, .12, .075, .045)

    fun noteOn(id: Int, hz: Double) {
        synchronized(lock) {
            val existing = voices.firstOrNull { it.id == id }
            if (existing != null) {
                existing.freq = hz
                existing.held = true
            } else {
                if (voices.size >= 12) voices.removeAt(0)
                voices.add(Voice(id, hz))
            }
            if (!alive) {
                alive = true
                val t = Thread { runLoop() }
                t.isDaemon = true
                t.start()
            }
        }
    }

    fun noteOff(id: Int) {
        synchronized(lock) { voices.firstOrNull { it.id == id }?.held = false }
    }

    fun release() {
        synchronized(lock) {
            voices.clear()
            alive = false
        }
    }

    private fun isAlive(): Boolean = synchronized(lock) { alive }

    private fun runLoop() {
        val rate = 44100
        var track: AudioTrack? = null
        try {
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(2048)
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(min)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = t
            t.play()
            val n = 512
            val mix = DoubleArray(n)
            val out = ShortArray(n)
            val attack = 1.0 / (0.012 * rate)
            val relStep = 1.0 / (0.09 * rate)
            var idle = 0
            while (isAlive()) {
                val list = synchronized(lock) { ArrayList(voices) }
                if (list.isEmpty()) {
                    idle++
                    if (idle > 750) {
                        val stop = synchronized(lock) {
                            if (voices.isEmpty()) { alive = false; true } else false
                        }
                        if (stop) break
                        idle = 0
                    }
                    Thread.sleep(4)
                    continue
                }
                idle = 0
                java.util.Arrays.fill(mix, 0.0)
                for (v in list) {
                    val f = v.freq
                    val inc = 2 * PI * f / rate
                    var nh = 0
                    for (h in weights.indices) if (f * (h + 1) < 20000.0) nh = h + 1
                    var ph = v.phase
                    var g = v.gain
                    val up = v.held
                    for (i in 0 until n) {
                        if (up) {
                            if (g < 1.0) g = minOf(1.0, g + attack)
                        } else {
                            g = maxOf(0.0, g - relStep)
                        }
                        var s = 0.0
                        for (h in 0 until nh) s += weights[h] * sin(ph * (h + 1) + h * 0.13)
                        mix[i] += s * g * 0.22
                        ph += inc
                        if (ph >= 2 * PI) ph -= 2 * PI
                    }
                    v.phase = ph
                    v.gain = g
                }
                for (i in 0 until n) {
                    out[i] = (tanh(mix[i]) * 0.9 * 32767).toInt().coerceIn(-32768, 32767).toShort()
                }
                t.write(out, 0, n)
                synchronized(lock) { voices.removeAll { !it.held && it.gain <= 0.0005 } }
            }
        } catch (_: Exception) {
            synchronized(lock) { alive = false }
        } finally {
            try { track?.pause(); track?.flush(); track?.stop() } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
        }
    }
}

// ---------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------
private val cream = Color(0xFFF5E6C8)

@Composable
private fun PianoKey(
    modifier: Modifier,
    black: Boolean,
    pressed: Boolean,
    letter: String,
    west: String,
    hz: String,
    emphasis: Color?,
    onDown: () -> Unit,
    onUp: () -> Unit
) {
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    val shape = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
    val brush = if (black) {
        if (pressed) Brush.verticalGradient(listOf(Color(0xFF8A5A1E), Color(0xFFB9812F)))
        else Brush.verticalGradient(listOf(Color(0xFF0E0E0E), Color(0xFF3A2A20)))
    } else {
        if (pressed) Brush.verticalGradient(listOf(Color(0xFFF2C46B), Color(0xFFE0A33C)))
        else Brush.verticalGradient(listOf(Color(0xFFFFFDF6), Color(0xFFE6DCC4)))
    }
    Box(
        modifier = modifier
            .background(brush, shape)
            .border(1.dp, Color(0xFF2B1B10), shape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    down()
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                            val change = event.changes.firstOrNull { it.id == first.id } ?: break
                            if (!change.pressed || change.isConsumed) break
                        }
                    } finally {
                        up()
                    }
                }
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(bottom = 6.dp)
        ) {
            Text(hz, fontSize = 8.sp, color = if (black) Color(0xFFD8C9A8) else Color(0xFF6B5A44))
            Text(letter, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                color = emphasis ?: (if (black) Color(0xFFFFF3D6) else Color(0xFF2B1B10)))
            Text(west, fontSize = 10.sp, color = if (black) Color(0xFFD8C9A8) else Color(0xFF6B5A44))
        }
    }
}

@Composable
private fun ManualRow(
    i: Int,
    saHz: Double,
    ratios: SnapshotStateList<Double>,
    choices: SnapshotStateList<String>
) {
    var text by remember { mutableStateOf("%.4f".format(saHz * ratios[i])) }
    val locked = i == 0
    val pad = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${noteNames[i]} (${noteShort[i]})", fontWeight = FontWeight.Medium)
        if (!locked) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in listOf("1st", "2nd", "Custom")) {
                    val onClick = {
                        choices[i] = c
                        if (c == "1st") {
                            ratios[i] = firstRatios[i]
                            text = "%.4f".format(saHz * ratios[i])
                        } else if (c == "2nd") {
                            ratios[i] = secondRatios[i]
                            text = "%.4f".format(saHz * ratios[i])
                        }
                    }
                    if (choices[i] == c) {
                        Button(onClick = onClick, contentPadding = pad) { Text(c, fontSize = 12.sp) }
                    } else {
                        OutlinedButton(onClick = onClick, contentPadding = pad) { Text(c, fontSize = 12.sp) }
                    }
                }
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                text = raw
                val hz = raw.replace(',', '.').toDoubleOrNull()
                if (hz != null && saHz > 0 && hz / saHz in 0.5..2.0) {
                    ratios[i] = hz / saHz
                    choices[i] = "Custom"
                }
            },
            label = { Text("Hz") },
            enabled = !locked,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ShrutiReedScreen(context: Context) {
    val engine = remember { ReedEngine() }
    DisposableEffect(Unit) { onDispose { engine.release() } }
    val prefs = remember { context.getSharedPreferences("shruti_reed", Context.MODE_PRIVATE) }

    var saHz by remember { mutableDoubleStateOf(prefs.getString("sa_hz", null)?.toDoubleOrNull() ?: 120.0) }
    var refOct by remember { mutableIntStateOf(prefs.getInt("ref_oct", 3)) }
    var mode by remember { mutableStateOf(TuningMode.FIRST) }
    val ratios = remember { mutableStateListOf<Double>().apply { addAll(firstRatios) } }
    val choices = remember { mutableStateListOf<String>().apply { repeat(12) { add("1st") } } }
    var pressedKeys by remember { mutableStateOf(setOf<Int>()) }
    var info by remember { mutableStateOf("Touch a key to play") }
    var profiles by remember { mutableStateOf(loadProfiles(context)) }
    var profileName by remember { mutableStateOf("") }
    var modeMenu by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var showLoad by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val whiteW = 54.dp
    val blackW = 34.dp
    val whitePx = with(LocalDensity.current) { whiteW.toPx() }
    val scroll = rememberScrollState(initial = (2 * 7 * whitePx).toInt())

    fun keyHz(k: Int): Double =
        saHz * ratios[k % 12] * 2.0.pow((1 + k / 12 - refOct).toDouble())

    fun applyMode(m: TuningMode) {
        mode = m
        if (m == TuningMode.FIRST) {
            for (i in 0 until 12) { ratios[i] = firstRatios[i]; choices[i] = "1st" }
        } else if (m == TuningMode.SECOND) {
            for (i in 0 until 12) { ratios[i] = secondRatios[i]; choices[i] = "2nd" }
        }
        info = m.title
    }

    fun saveProfile() {
        val name = profileName.trim()
        if (name.isEmpty()) { info = "Enter a name first"; return }
        val updated = profiles.filterNot { it.name.equals(name, true) } +
            SavedProfile(name, (0 until 12).map { saHz * ratios[it] }, choices.toList())
        profiles = updated
        persistProfiles(context, updated)
        info = "Saved: $name"
        showSave = false
    }

    fun loadProfile(p: SavedProfile) {
        val base = p.values.getOrNull(0)?.takeIf { it > 0 } ?: saHz
        for (i in 0 until 12) {
            val v = p.values.getOrNull(i)
            if (v != null) ratios[i] = v / base
            choices[i] = p.choices.getOrElse(i) { "Custom" }
        }
        if (base in 10.0..2000.0) saHz = base
        mode = TuningMode.MANUAL
        profileName = p.name
        info = "Loaded: ${p.name}"
        showLoad = false
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(Color(0xFF2B1B10)).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // ---- header with the mode menu at the top right ----
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("SHRUTI REED", color = cream, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Sa ${"%.2f".format(saHz)} Hz = C$refOct", color = cream, fontSize = 12.sp)
                }
                Box {
                    OutlinedButton(onClick = { modeMenu = true }) { Text("${mode.title} ▾", color = cream) }
                    DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                        TuningMode.values().forEach { m ->
                            DropdownMenuItem(
                                text = { Text((if (mode == m) "✓  " else "     ") + m.title) },
                                onClick = { applyMode(m); modeMenu = false }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Sa & octave settings") },
                            onClick = { modeMenu = false; showSettings = true }
                        )
                    }
                }
            }

            Text(info, color = Color(0xFFFFD27A), fontSize = 16.sp,
                fontWeight = FontWeight.Bold, maxLines = 1)

            if (mode == TuningMode.MANUAL) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { showEdit = true }, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(4.dp)) { Text("Edit notes", color = cream, fontSize = 13.sp) }
                    OutlinedButton(onClick = { showSave = true }, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(4.dp)) { Text("Save", color = cream, fontSize = 13.sp) }
                    OutlinedButton(onClick = { showLoad = true }, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(4.dp)) { Text("Saved (${profiles.size})", color = cream, fontSize = 13.sp) }
                }
            }

            // ---- jump to an octave ----
            Row(Modifier.fillMaxWidth()) {
                for (o in 1..8) {
                    TextButton(
                        onClick = { scope.launch { scroll.animateScrollTo(((o - 1) * 7 * whitePx).toInt()) } },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(0.dp)
                    ) { Text("C$o", color = cream, fontSize = 13.sp) }
                }
            }

            // ---- harmonium keyboard ----
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .background(Color(0xFF5A3517), RoundedCornerShape(10.dp))
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            ) {
                Box(Modifier.fillMaxHeight().horizontalScroll(scroll).width(whiteW * totalWhites)) {
                    for (k in 0 until KEY_COUNT) {
                        val pos = k % 12
                        if (!isBlackPos[pos]) {
                            val oct = 1 + k / 12
                            PianoKey(
                                modifier = Modifier.offset(x = whiteW * whiteBefore[k]).width(whiteW).fillMaxHeight(),
                                black = false,
                                pressed = k in pressedKeys,
                                letter = noteShort[pos],
                                west = "${westNames[pos]}$oct",
                                hz = "%.1f".format(keyHz(k)),
                                emphasis = if (pos == 0) Color(0xFFC62828) else if (pos == 7) Color(0xFF1565C0) else null,
                                onDown = {
                                    pressedKeys = pressedKeys + k
                                    engine.noteOn(k, keyHz(k))
                                    info = "${noteNames[pos]} (${noteShort[pos]}) ${westNames[pos]}$oct  %.2f Hz".format(keyHz(k))
                                },
                                onUp = {
                                    pressedKeys = pressedKeys - k
                                    engine.noteOff(k)
                                }
                            )
                        }
                    }
                    for (k in 0 until KEY_COUNT) {
                        val pos = k % 12
                        if (isBlackPos[pos]) {
                            val oct = 1 + k / 12
                            PianoKey(
                                modifier = Modifier.offset(x = whiteW * whiteBefore[k] - blackW / 2)
                                    .width(blackW).fillMaxHeight(0.62f),
                                black = true,
                                pressed = k in pressedKeys,
                                letter = noteShort[pos],
                                west = "${westNames[pos]}$oct",
                                hz = "%.1f".format(keyHz(k)),
                                emphasis = null,
                                onDown = {
                                    pressedKeys = pressedKeys + k
                                    engine.noteOn(k, keyHz(k))
                                    info = "${noteNames[pos]} (${noteShort[pos]}) ${westNames[pos]}$oct  %.2f Hz".format(keyHz(k))
                                },
                                onUp = {
                                    pressedKeys = pressedKeys - k
                                    engine.noteOff(k)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- Sa & octave settings ----
    if (showSettings) {
        var saTxt by remember { mutableStateOf("%.2f".format(saHz)) }
        var octTxt by remember { mutableStateOf(refOct.toString()) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Sa & octave") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(saTxt, { saTxt = it }, label = { Text("Sa frequency (Hz)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(octTxt, { octTxt = it }, label = { Text("This Sa is in octave (1-8)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    Text("All other octaves are exact doublings / halvings of this Sa.", fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val s = saTxt.replace(',', '.').toDoubleOrNull()
                    val o = octTxt.toIntOrNull()
                    if (s != null && s in 10.0..2000.0) saHz = s
                    if (o != null && o in 1..8) refOct = o
                    prefs.edit().putString("sa_hz", saHz.toString()).putInt("ref_oct", refOct).apply()
                    showSettings = false
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Cancel") } }
        )
    }

    // ---- Manual arrangement: edit 12 notes ----
    if (showEdit) {
        AlertDialog(
            onDismissRequest = { showEdit = false },
            title = { Text("Edit notes (octave C$refOct)") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (i in 0 until 12) ManualRow(i, saHz, ratios, choices)
                }
            },
            confirmButton = { TextButton(onClick = { showEdit = false }) { Text("Done") } }
        )
    }

    // ---- Save ----
    if (showSave) {
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save arrangement") },
            text = {
                OutlinedTextField(profileName, { profileName = it },
                    label = { Text("Name (e.g. Raag Bhairav)") }, singleLine = true)
            },
            confirmButton = { TextButton(onClick = { saveProfile() }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Cancel") } }
        )
    }

    // ---- Load / delete ----
    if (showLoad) {
        AlertDialog(
            onDismissRequest = { showLoad = false },
            title = { Text("Saved arrangements") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (profiles.isEmpty()) Text("Nothing saved yet.")
                    profiles.forEach { p ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, modifier = Modifier.weight(1f))
                            TextButton(onClick = { loadProfile(p) }) { Text("Load") }
                            TextButton(onClick = {
                                profiles = profiles.filterNot { it.name == p.name }
                                persistProfiles(context, profiles)
                            }) { Text("Delete") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLoad = false }) { Text("Close") } }
        )
    }
}

private fun persistProfiles(context: Context, profiles: List<SavedProfile>) {
    val array = JSONArray()
    profiles.forEach { p ->
        val obj = JSONObject()
        obj.put("name", p.name)
        obj.put("values", JSONArray(p.values))
        obj.put("choices", JSONArray(p.choices))
        array.put(obj)
    }
    context.getSharedPreferences("shruti_reed", Context.MODE_PRIVATE)
        .edit().putString("profiles", array.toString()).apply()
}

private fun loadProfiles(context: Context): List<SavedProfile> {
    return try {
        val raw = context.getSharedPreferences("shruti_reed", Context.MODE_PRIVATE)
            .getString("profiles", "[]") ?: "[]"
        val array = JSONArray(raw)
        (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            val vals = obj.getJSONArray("values")
            val ch = obj.getJSONArray("choices")
            SavedProfile(obj.getString("name"),
                (0 until vals.length()).map { vals.getDouble(it) },
                (0 until ch.length()).map { ch.getString(it) })
        }
    } catch (_: Exception) { emptyList() }
}
