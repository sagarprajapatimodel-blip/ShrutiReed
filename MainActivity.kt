package com.example.shrutireed

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tanh

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ShrutiReedScreen(applicationContext) } }
    }
}

private data class NoteSpec(val label: String, val short: String, val semitone: Int, val locked: Boolean = false)

// Twelve chromatic positions relative to the chosen tonic Sa.
private val noteSpecs = listOf(
    NoteSpec("Sa", "S", 0, true),
    NoteSpec("Komal Re", "r", 1),
    NoteSpec("Shuddh Re", "R", 2),
    NoteSpec("Komal Ga", "g", 3),
    NoteSpec("Shuddh Ga", "G", 4),
    NoteSpec("Shuddh Ma", "m", 5),
    NoteSpec("Tivra Ma", "M", 6),
    NoteSpec("Pa", "P", 7, true),
    NoteSpec("Komal Dha", "d", 8),
    NoteSpec("Shuddh Dha", "D", 9),
    NoteSpec("Komal Ni", "n", 10),
    NoteSpec("Shuddh Ni", "N", 11)
)

private enum class TuningMode(val title: String) {
    EQ("EQ Tuning"),
    FIRST("All 1st Shruti"),
    SECOND("All 2nd Shruti"),
    MANUAL("Manual Arrangement")
}

private data class SavedProfile(val name: String, val values: List<Double>, val choices: List<String>)

private class ReedVoice {
    @Volatile private var running = false
    @Volatile private var frequency = 261.33
    private var track: AudioTrack? = null

    fun play(hz: Double) {
        frequency = hz.coerceIn(20.0, 5000.0)
        if (running) return
        running = true
        Thread {
            val rate = 44100
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
            val audio = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(min * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
            track = audio
            val buffer = ShortArray(1024)
            var phase = 0.0
            val weights = doubleArrayOf(1.0, .62, .34, .20, .12, .075, .045)
            try {
                audio.play()
                while (running) {
                    val f = frequency
                    for (i in buffer.indices) {
                        var sample = 0.0
                        for (h in weights.indices) sample += weights[h] * sin(phase * (h + 1) + h * .13)
                        buffer[i] = (tanh(sample * .72) / 1.8 * 32767).toInt()
                            .coerceIn(-32768, 32767).toShort()
                        phase += 2 * PI * f / rate
                        if (phase >= 2 * PI) phase %= 2 * PI
                    }
                    audio.write(buffer, 0, buffer.size)
                }
            } catch (_: Exception) {
            } finally {
                try { audio.pause(); audio.flush(); audio.stop() } catch (_: Exception) {}
                audio.release()
                track = null
                running = false
            }
        }.start()
    }
    fun stop() { running = false }
}

@Composable
private fun ShrutiReedScreen(context: Context) {
    val voice = remember { ReedVoice() }
    DisposableEffect(Unit) { onDispose { voice.stop() } }

    var saText by remember { mutableStateOf("120.00") }
    var paText by remember { mutableStateOf("180.00") }
    var mode by remember { mutableStateOf(TuningMode.EQ) }
    val values = remember { mutableStateListOf<Double>().apply {
        repeat(12) { i -> add(261.33 * Math.pow(2.0, i / 12.0)) }
    } }
    val choices = remember { mutableStateListOf<String>().apply { repeat(12) { add("1st") } } }
    var active by remember { mutableIntStateOf(-1) }
    var status by remember { mutableStateOf("Choose a note to play") }
    var profileName by remember { mutableStateOf("") }
    var profiles by remember { mutableStateOf(loadProfiles(context)) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var selectedProfile by remember { mutableStateOf("") }

    // Ratios from the user's 22 Shruti frequency table (Sa = 1/1, Pa = 3/2 fixed).
    // 1st = first shruti of the pair (r1, R1, g1, G1, m1, M1, d1, D1, n1, N1)
    // 2nd = second shruti of the pair (r2, R2, g2, G2, m2, M2, d2, D2, n2, N2)
    val firstRatios = listOf(1.0, 256.0/243, 10.0/9, 32.0/27, 5.0/4, 4.0/3,
        45.0/32, 3.0/2, 128.0/81, 5.0/3, 16.0/9, 15.0/8)
    val secondRatios = listOf(1.0, 16.0/15, 9.0/8, 6.0/5, 81.0/64, 27.0/20,
        729.0/512, 3.0/2, 8.0/5, 27.0/16, 9.0/5, 243.0/128)

    fun sa(): Double = saText.toDoubleOrNull()?.takeIf { it in 20.0..2000.0 } ?: 120.0
    fun pa(): Double = paText.toDoubleOrNull()?.takeIf { it in 20.0..5000.0 } ?: (sa() * 1.5)

    fun applyMode(newMode: TuningMode) {
        mode = newMode
        val tonic = sa()
        val pancham = pa()
        for (i in 0 until 12) {
            values[i] = when (newMode) {
                TuningMode.EQ -> tonic * Math.pow(2.0, i / 12.0)
                TuningMode.FIRST -> if (i == 0) tonic else if (i == 7) pancham else tonic * firstRatios[i]
                TuningMode.SECOND -> if (i == 0) tonic else if (i == 7) pancham else tonic * secondRatios[i]
                TuningMode.MANUAL -> values[i]
            }
            if (newMode == TuningMode.FIRST) choices[i] = "1st"
            if (newMode == TuningMode.SECOND) choices[i] = "2nd"
        }
        status = "${newMode.title} applied"
    }

    fun saveProfile() {
        val name = profileName.trim()
        if (name.isEmpty()) { status = "Enter a name for this tuning"; return }
        val updated = profiles.filterNot { it.name.equals(name, true) } +
            SavedProfile(name, values.toList(), choices.toList())
        profiles = updated
        persistProfiles(context, updated)
        status = "Saved tuning: $name"
        showProfileDialog = false
    }

    fun loadProfile(profile: SavedProfile) {
        for (i in 0 until 12) {
            values[i] = profile.values.getOrElse(i) { values[i] }
            choices[i] = profile.choices.getOrElse(i) { "Custom" }
        }
        mode = TuningMode.MANUAL
        profileName = profile.name
        status = "Loaded ${profile.name}"
    }

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("SHRUTI REED", style = MaterialTheme.typography.headlineMedium)
            Text("12-note chromatic harmonium • frequency-first tuning",
                style = MaterialTheme.typography.bodyMedium)

            Text("TUNING MODE", style = MaterialTheme.typography.titleSmall)
            TuningMode.values().forEach { option ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(Modifier.weight(1f)) {
                        RadioButton(selected = mode == option, onClick = { applyMode(option) })
                        Text(option.title, modifier = Modifier.padding(top = 12.dp))
                    }
                    if (option == TuningMode.MANUAL) {
                        Text("Edit & save", modifier = Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(saText, { saText = it }, label = { Text("Sa Hz") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(paText, { paText = it }, label = { Text("Pa Hz") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f), singleLine = true)
            }
            Text("Sa and Pa are fixed in the three preset modes. In Manual mode, you can edit all 12 notes, including Pa, for experiments.",
                style = MaterialTheme.typography.bodySmall)

            if (mode == TuningMode.MANUAL) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(profileName, { profileName = it },
                        label = { Text("Arrangement name") }, modifier = Modifier.weight(1f),
                        singleLine = true)
                    Button(onClick = { saveProfile() }) { Text("Save") }
                }
                if (profiles.isNotEmpty()) {
                    Text("SAVED ARRANGEMENTS", style = MaterialTheme.typography.titleSmall)
                    profiles.forEach { profile ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(profile.name, modifier = Modifier.weight(1f).padding(top = 10.dp))
                            TextButton(onClick = { loadProfile(profile) }) { Text("Load") }
                            TextButton(onClick = {
                                profiles = profiles.filterNot { it.name == profile.name }
                                persistProfiles(context, profiles)
                                status = "Deleted ${profile.name}"
                            }) { Text("Delete") }
                        }
                    }
                }
            }

            Text(status, style = MaterialTheme.typography.bodySmall)
            Text("HARMONIUM KEYBOARD", style = MaterialTheme.typography.titleLarge)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                noteSpecs.forEachIndexed { i, note ->
                    Button(onClick = {
                        active = i
                        voice.play(values[i])
                        status = "Playing ${note.label}: %.4f Hz".format(values[i])
                    }) { Text(note.short) }
                }
            }
            OutlinedButton(onClick = {
                voice.stop()
                active = -1
                status = "Sound stopped"
            }, modifier = Modifier.fillMaxWidth()) { Text("STOP") }

            Text("NOTE FREQUENCIES", style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(noteSpecs) { index, note ->
                    Card {
                        Column(Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${note.label} (${note.short})", style = MaterialTheme.typography.titleMedium)
                                if (note.locked && mode != TuningMode.MANUAL) {
                                    Text("FIXED", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = "%.4f".format(values[index]),
                                    onValueChange = { raw ->
                                        raw.toDoubleOrNull()?.let { hz ->
                                            if (hz in 20.0..5000.0) {
                                                values[index] = hz
                                                choices[index] = "Custom"
                                                if (mode != TuningMode.MANUAL) mode = TuningMode.MANUAL
                                            }
                                        }
                                    },
                                    label = { Text("Hz") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f), singleLine = true
                                )
                                if (mode == TuningMode.MANUAL && !note.locked) {
                                    var expanded by remember { mutableStateOf(false) }
                                    Box {
                                        OutlinedButton(onClick = { expanded = true }) { Text(choices[index]) }
                                        DropdownMenu(expanded, { expanded = false }) {
                                            listOf("1st", "2nd", "Custom").forEach { choice ->
                                                DropdownMenuItem(text = { Text(choice) }, onClick = {
                                                    choices[index] = choice
                                                    val tonic = sa()
                                                    values[index] = when (choice) {
                                                        "1st" -> tonic * firstRatios[index]
                                                        "2nd" -> tonic * secondRatios[index]
                                                        else -> values[index]
                                                    }
                                                    expanded = false
                                                })
                                            }
                                        }
                                    }
                                }
                                Button(onClick = {
                                    active = index
                                    voice.play(values[index])
                                    status = "Playing ${note.label}: %.4f Hz".format(values[index])
                                }) { Text("Play") }
                            }
                        }
                    }
                }
            }
            Text("1st / 2nd ratios come from your 22 Shruti frequency table (Sa = 120 Hz).",
                style = MaterialTheme.typography.bodySmall)
        }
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
