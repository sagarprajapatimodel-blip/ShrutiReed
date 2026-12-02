package com.example.shrutireed

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ShrutiReedScreen(applicationContext) } }
    }
}

// ---------------------------------------------------------------------------
// Note data. 12 notes per octave, keys run C1 ... C8 (85 keys).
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

private val zoomSteps = listOf(26, 34, 42, 54, 68, 84, 104, 128)
private val toneNames = listOf("Volume", "Bass", "Treble", "Sharp", "Reverb")

private val cream = Color(0xFFF5E6C8)

private enum class TuningMode(val title: String) {
    FIRST("All Shruti 1st"),
    SECOND("All Shruti 2nd"),
    MANUAL("Manual Arrangement")
}

private data class SavedProfile(val name: String, val values: List<Double>, val choices: List<String>)

private fun signed(v: Int): String = if (v > 0) "+$v" else "$v"

// ---------------------------------------------------------------------------
// Small UI pieces
// ---------------------------------------------------------------------------
@Composable
private fun CircleBtn(text: String, onClick: () -> Unit, size: Int = 36) {
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .border(1.dp, cream.copy(alpha = 0.7f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = cream, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ChipButton(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.height(36.dp).clip(shape)
            .border(1.dp, cream.copy(alpha = 0.7f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = cream, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun PianoKey(
    modifier: Modifier,
    black: Boolean,
    pressed: Boolean,
    widthDp: Float,
    indian: String?,
    west: String?,
    hz: String?,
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
    val small = (widthDp * 0.20f).coerceIn(6f, 11f).sp
    val big = (widthDp * 0.40f).coerceIn(11f, 24f).sp
    val subColor = if (black) Color(0xFFD8C9A8) else Color(0xFF6B5A44)
    val mainColor = if (black) Color(0xFFFFF3D6) else Color(0xFF2B1B10)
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
            if (hz != null) Text(hz, fontSize = small, color = subColor, maxLines = 1, softWrap = false)
            if (indian != null) Text(indian, fontSize = big, fontWeight = FontWeight.Bold,
                color = emphasis ?: mainColor, maxLines = 1, softWrap = false)
            if (west != null) Text(west, fontSize = small, color = if (indian == null && emphasis != null) emphasis else subColor,
                maxLines = 1, softWrap = false)
        }
    }
}

/** The octave dragger: numbers 1..8 with a draggable window showing which part of the keyboard is on screen. */
@Composable
private fun OctaveStrip(modifier: Modifier, scroll: ScrollState, contentPx: Float, viewportPx: Int) {
    var stripPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val scale = if (contentPx > 0f && stripPx > 0) stripPx / contentPx else 0f
    val minHandle = with(density) { 34.dp.toPx() }
    val handleW = max(minHandle, viewportPx * scale)
    val handleX = scroll.value * scale

    fun seek(x: Float) {
        if (stripPx <= 0 || contentPx <= 0f) return
        val target = (x / stripPx) * contentPx - viewportPx / 2f
        val maxScroll = if (scroll.maxValue == Int.MAX_VALUE) contentPx else scroll.maxValue.toFloat()
        val clamped = target.coerceIn(0f, max(0f, maxScroll))
        scroll.dispatchRawDelta(clamped - scroll.value)
    }

    Column(
        modifier.onSizeChanged { stripPx = it.width }
            .pointerInput(contentPx, viewportPx, stripPx) {
                awaitEachGesture {
                    val dn = awaitFirstDown()
                    seek(dn.position.x)
                    dn.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val ch = event.changes.firstOrNull { it.id == dn.id } ?: break
                        if (!ch.pressed) break
                        seek(ch.position.x)
                        ch.consume()
                    }
                }
            }
    ) {
        Box(
            Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF1B100A))
        ) {
            Box(
                Modifier.offset { IntOffset(handleX.roundToInt(), 0) }
                    .width(with(density) { handleW.toDp() })
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFD9A441)),
                contentAlignment = Alignment.Center
            ) {
                Text("‹ ▮ ›", color = Color(0xFF2B1B10), fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Box(Modifier.fillMaxWidth().height(16.dp)) {
            for (o in 1..8) {
                val x = (((o - 1) * 7f / totalWhites) * stripPx).roundToInt()
                Text("$o", color = cream, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.offset { IntOffset(x, 0) })
            }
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

// ---------------------------------------------------------------------------
// Main screen
// ---------------------------------------------------------------------------
@Composable
private fun ShrutiReedScreen(context: Context) {
    val ctx = LocalContext.current
    val engine = remember { ReedEngine(context) }
    val recorder = remember { AppRecorder(context, engine) }
    DisposableEffect(Unit) {
        engine.start()
        onDispose { engine.release() }
    }
    val prefs = remember { context.getSharedPreferences("shruti_reed", Context.MODE_PRIVATE) }

    // ---- tuning state ----
    var saHz by remember { mutableDoubleStateOf(prefs.getString("sa_hz", null)?.toDoubleOrNull() ?: 120.0) }
    var saKey by remember {
        mutableIntStateOf(prefs.getInt("sa_key", (prefs.getInt("ref_oct", 3) - 1) * 12).coerceIn(0, KEY_COUNT - 1))
    }
    var transpose by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf(TuningMode.FIRST) }
    val ratios = remember { mutableStateListOf<Double>().apply { addAll(firstRatios) } }
    val choices = remember { mutableStateListOf<String>().apply { repeat(12) { add("1st") } } }

    // ---- sound state ----
    var instIdx by remember { mutableIntStateOf(prefs.getInt("inst", 0).coerceIn(0, instruments.size - 1)) }
    var fadeIn by remember { mutableDoubleStateOf(prefs.getString("fade_in", null)?.toDoubleOrNull() ?: 0.03) }
    var fadeOut by remember { mutableDoubleStateOf(prefs.getString("fade_out", null)?.toDoubleOrNull() ?: 0.05) }
    val tone = remember {
        mutableStateListOf<Int>().apply {
            val saved = (prefs.getString("tone", "0,0,0,0,0") ?: "").split(",")
            for (i in 0 until 5) add(saved.getOrNull(i)?.toIntOrNull()?.coerceIn(-10, 10) ?: 0)
        }
    }

    // ---- view state ----
    var showWest by remember { mutableStateOf(prefs.getBoolean("lab_west", true)) }
    var showIndian by remember { mutableStateOf(prefs.getBoolean("lab_indian", true)) }
    var showFreq by remember { mutableStateOf(prefs.getBoolean("lab_freq", true)) }
    var locked by remember { mutableStateOf(prefs.getBoolean("locked", true)) }
    var zoomIdx by remember { mutableIntStateOf(prefs.getInt("zoom", 3).coerceIn(0, zoomSteps.size - 1)) }
    var pressedKeys by remember { mutableStateOf(setOf<Int>()) }
    var info by remember { mutableStateOf("Touch a key to play") }

    // ---- dialogs / menus ----
    var profiles by remember { mutableStateOf(loadProfiles(context)) }
    var profileName by remember { mutableStateOf("") }
    var modeMenu by remember { mutableStateOf(false) }
    var labelMenu by remember { mutableStateOf(false) }
    var scaleMenu by remember { mutableStateOf(false) }
    var recMenu by remember { mutableStateOf(false) }
    var instMenu by remember { mutableStateOf(false) }
    var showSa by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var showLoad by remember { mutableStateOf(false) }

    // ---- recording state ----
    var recKind by remember { mutableStateOf<RecKind?>(null) }
    var recSeconds by remember { mutableIntStateOf(0) }
    var pendingKind by remember { mutableStateOf<RecKind?>(null) }

    LaunchedEffect(instIdx, fadeIn, fadeOut, tone.toList()) {
        engine.configure(instIdx, fadeIn, fadeOut, tone.toList())
    }
    LaunchedEffect(saHz, saKey, instIdx, fadeIn, fadeOut, tone.toList(), showWest, showIndian, showFreq, locked, zoomIdx) {
        prefs.edit()
            .putString("sa_hz", saHz.toString())
            .putInt("sa_key", saKey)
            .putInt("inst", instIdx)
            .putString("fade_in", fadeIn.toString())
            .putString("fade_out", fadeOut.toString())
            .putString("tone", tone.joinToString(","))
            .putBoolean("lab_west", showWest)
            .putBoolean("lab_indian", showIndian)
            .putBoolean("lab_freq", showFreq)
            .putBoolean("locked", locked)
            .putInt("zoom", zoomIdx)
            .apply()
    }
    LaunchedEffect(recKind) {
        recSeconds = 0
        while (recKind != null) {
            delay(1000)
            recSeconds++
        }
    }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val whiteDp = zoomSteps[zoomIdx].toFloat()
    val whiteW = whiteDp.dp
    val blackDp = whiteDp * 0.62f
    val blackW = blackDp.dp
    val whitePx = with(density) { whiteW.toPx() }
    val contentPx = whitePx * totalWhites
    var viewportPx by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState(initial = (2 * 7 * whitePx).toInt())

    // ---- helpers ----
    fun baseHz(j: Int): Double {
        val d = j - saKey
        return saHz * ratios[d.mod(12)] * 2.0.pow(Math.floorDiv(d, 12).toDouble())
    }

    fun keyHz(k: Int): Double = baseHz(k + transpose)

    fun indianLabel(deg: Int): String {
        val base = noteShort[deg]
        if (deg == 0 || deg == 7) return base
        return when (mode) {
            TuningMode.FIRST -> base + "1"
            TuningMode.SECOND -> base + "2"
            TuningMode.MANUAL -> when (choices[deg]) {
                "1st" -> base + "1"
                "2nd" -> base + "2"
                else -> base + "*"
            }
        }
    }

    fun keyName(k: Int): String = westNames[k % 12] + (k / 12 + 1)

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

    fun changeZoom(delta: Int) {
        val newIdx = (zoomIdx + delta).coerceIn(0, zoomSteps.size - 1)
        if (newIdx == zoomIdx) return
        val factor = zoomSteps[newIdx].toFloat() / zoomSteps[zoomIdx].toFloat()
        val oldScroll = scroll.value
        zoomIdx = newIdx
        scope.launch {
            delay(80)
            scroll.scrollTo((oldScroll * factor).toInt())
        }
    }

    fun jumpToOctave(o: Int) {
        scope.launch { scroll.animateScrollTo(((o - 1) * 7 * whitePx).toInt()) }
    }

    // ---- recording helpers ----
    fun startVideoNow(kind: RecKind, code: Int, data: Intent) {
        val dm = ctx.resources.displayMetrics
        var w = max(dm.widthPixels, dm.heightPixels)
        var h = min(dm.widthPixels, dm.heightPixels)
        if (w > 1920) {
            val f = 1920f / w
            w = (w * f).toInt()
            h = (h * f).toInt()
        }
        w = w / 2 * 2
        h = h / 2 * 2
        recorder.startVideo(kind == RecKind.VIDEO_INSIDE, code, data, w, h, dm.densityDpi,
            { recKind = kind; info = "Recording screen..." },
            { msg -> recKind = null; info = "Screen recording failed: $msg" })
    }

    val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val k = pendingKind
        val d = res.data
        if (k != null && res.resultCode == Activity.RESULT_OK && d != null) {
            startVideoNow(k, res.resultCode, d)
        } else {
            info = "Screen recording cancelled"
        }
        pendingKind = null
    }

    fun launchConsent() {
        val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projLauncher.launch(mpm.createScreenCaptureIntent())
    }

    fun beginRecording(kind: RecKind) {
        if (kind == RecKind.AUDIO_INSIDE) {
            if (recorder.startAudioInside()) { recKind = kind; info = "Recording app sound..." }
            else info = "Could not start recording"
        } else if (kind == RecKind.AUDIO_OUTSIDE) {
            if (recorder.startAudioOutside()) { recKind = kind; info = "Recording from microphone..." }
            else info = "Could not start microphone recording"
        } else {
            pendingKind = kind
            launchConsent()
        }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val k = pendingKind
        if (granted && k != null) {
            if (k == RecKind.AUDIO_OUTSIDE) { pendingKind = null; beginRecording(k) }
            else beginRecording(k)
        } else {
            pendingKind = null
            info = "Microphone permission was not given"
        }
    }

    fun requestRecord(kind: RecKind) {
        val needMic = kind == RecKind.AUDIO_OUTSIDE || kind == RecKind.VIDEO_OUTSIDE
        val hasMic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (needMic && !hasMic) {
            pendingKind = kind
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            beginRecording(kind)
        }
    }

    fun stopRecording() {
        recKind = null
        info = "Saving recording..."
        recorder.stop { msg -> info = msg }
    }

    fun describe(k: Int): String {
        val deg = (k - saKey).mod(12)
        return "${indianLabel(deg)}  ${keyName(k)}  %.2f Hz".format(keyHz(k))
    }

    // ---------------------------------------------------------------------
    Scaffold(containerColor = Color(0xFF2B1B10)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // ---------- top row ----------
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Image(painterResource(R.drawable.ic_logo), contentDescription = "Logo",
                        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)))

                    // 3. what to show on the keys
                    Box {
                        CircleBtn("CDE", { labelMenu = true })
                        DropdownMenu(expanded = labelMenu, onDismissRequest = { labelMenu = false }) {
                            DropdownMenuItem(
                                text = { Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = showWest, onCheckedChange = null)
                                    Text("  Western name (C C♯ D ... B)")
                                } },
                                onClick = { showWest = !showWest })
                            DropdownMenuItem(
                                text = { Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = showIndian, onCheckedChange = null)
                                    Text("  Indian name (S r1 R1 ... N1)")
                                } },
                                onClick = { showIndian = !showIndian })
                            DropdownMenuItem(
                                text = { Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = showFreq, onCheckedChange = null)
                                    Text("  Frequency (Hz)")
                                } },
                                onClick = { showFreq = !showFreq })
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = !showWest && !showIndian && !showFreq, onCheckedChange = null)
                                    Text("  None (clear keys)")
                                } },
                                onClick = { showWest = false; showIndian = false; showFreq = false })
                        }
                    }

                    // 4. lock finger-drag octave movement
                    CircleBtn(if (locked) "🔒" else "🔓", {
                        locked = !locked
                        info = if (locked) "Octave scroll by finger: LOCKED (use the octave bar)" else "Octave scroll by finger: unlocked"
                    })

                    // 5. scale changer (transpose)
                    Row(
                        Modifier.height(36.dp).border(1.dp, cream.copy(alpha = 0.7f), RoundedCornerShape(8.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.width(30.dp).fillMaxHeight().clickable { if (transpose > -12) transpose-- },
                            contentAlignment = Alignment.Center) { Text("−", color = cream, fontSize = 18.sp) }
                        Box {
                            Text("Scale ${signed(transpose)}", color = cream, fontSize = 13.sp, maxLines = 1,
                                modifier = Modifier.clickable { scaleMenu = true }.padding(horizontal = 4.dp, vertical = 8.dp))
                            DropdownMenu(expanded = scaleMenu, onDismissRequest = { scaleMenu = false }) {
                                for (s in 12 downTo -12) {
                                    DropdownMenuItem(
                                        text = { Text((if (s == transpose) "✓  " else "     ") + signed(s)) },
                                        onClick = { transpose = s; scaleMenu = false })
                                }
                            }
                        }
                        Box(Modifier.width(30.dp).fillMaxHeight().clickable { if (transpose < 12) transpose++ },
                            contentAlignment = Alignment.Center) { Text("+", color = cream, fontSize = 18.sp) }
                    }

                    // 6. record
                    Box {
                        val rk = recKind
                        val label = if (rk != null) "■ %02d:%02d".format(recSeconds / 60, recSeconds % 60) else "● Record"
                        ChipButton(label, {
                            if (recKind != null) stopRecording() else recMenu = true
                        })
                        DropdownMenu(expanded = recMenu, onDismissRequest = { recMenu = false }) {
                            DropdownMenuItem(text = { Text("Audio - from inside (app sound only)") },
                                onClick = { recMenu = false; requestRecord(RecKind.AUDIO_INSIDE) })
                            DropdownMenuItem(text = { Text("Audio - from outside (microphone)") },
                                onClick = { recMenu = false; requestRecord(RecKind.AUDIO_OUTSIDE) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Video - audio from inside") },
                                onClick = { recMenu = false; requestRecord(RecKind.VIDEO_INSIDE) })
                            DropdownMenuItem(text = { Text("Video - audio from outside (mic)") },
                                onClick = { recMenu = false; requestRecord(RecKind.VIDEO_OUTSIDE) })
                        }
                    }

                    // 10. instrument
                    Box {
                        ChipButton("${instruments[instIdx].name} ▾", { instMenu = true })
                        DropdownMenu(expanded = instMenu, onDismissRequest = { instMenu = false }) {
                            instruments.forEachIndexed { i, ins ->
                                DropdownMenuItem(
                                    text = { Text((if (i == instIdx) "✓  " else "     ") + ins.name) },
                                    onClick = { instIdx = i; instMenu = false })
                            }
                        }
                    }

                    // 9. Sa
                    ChipButton("Sa ${keyName(saKey)} · ${"%.1f".format(saHz)} Hz", { showSa = true })

                    // 8. settings
                    CircleBtn("⚙", { showSettings = true })
                }

                // mode menu (top right)
                Box {
                    ChipButton("${mode.title} ▾", { modeMenu = true })
                    DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                        TuningMode.values().forEach { m ->
                            DropdownMenuItem(
                                text = { Text((if (mode == m) "✓  " else "     ") + m.title) },
                                onClick = { applyMode(m); modeMenu = false }
                            )
                        }
                        if (mode == TuningMode.MANUAL) {
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Edit notes...") },
                                onClick = { modeMenu = false; showEdit = true })
                            DropdownMenuItem(text = { Text("Save arrangement...") },
                                onClick = { modeMenu = false; showSave = true })
                            DropdownMenuItem(text = { Text("Saved arrangements (${profiles.size})...") },
                                onClick = { modeMenu = false; showLoad = true })
                        }
                    }
                }
            }

            // ---------- octave dragger + zoom ----------
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OctaveStrip(Modifier.weight(1f), scroll, contentPx, viewportPx)
                CircleBtn("−", { changeZoom(-1) }, 32)
                CircleBtn("+", { changeZoom(1) }, 32)
            }

            // ---------- keyboard ----------
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .background(Color(0xFF5A3517), RoundedCornerShape(10.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Text(info, color = Color(0xFFFFD27A), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, modifier = Modifier.height(16.dp))
                Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewportPx = it.width }) {
                    Box(Modifier.fillMaxHeight().horizontalScroll(scroll, enabled = !locked).width(whiteW * totalWhites)) {
                        for (k in 0 until KEY_COUNT) {
                            val pos = k % 12
                            if (!isBlackPos[pos]) {
                                val deg = (k - saKey).mod(12)
                                PianoKey(
                                    modifier = Modifier.offset(x = whiteW * whiteBefore[k]).width(whiteW).fillMaxHeight(),
                                    black = false,
                                    pressed = k in pressedKeys,
                                    widthDp = whiteDp,
                                    indian = if (showIndian) indianLabel(deg) else null,
                                    west = if (showWest) keyName(k) else null,
                                    hz = if (showFreq) "%.1f".format(keyHz(k)) else null,
                                    emphasis = if (deg == 0) Color(0xFFC62828) else if (deg == 7) Color(0xFF1565C0) else null,
                                    onDown = {
                                        engine.noteOn(k, keyHz(k))
                                        pressedKeys = pressedKeys + k
                                        info = describe(k)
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
                                val deg = (k - saKey).mod(12)
                                PianoKey(
                                    modifier = Modifier.offset(x = whiteW * whiteBefore[k] - blackW / 2)
                                        .width(blackW).fillMaxHeight(0.62f),
                                    black = true,
                                    pressed = k in pressedKeys,
                                    widthDp = blackDp,
                                    indian = if (showIndian) indianLabel(deg) else null,
                                    west = if (showWest) keyName(k) else null,
                                    hz = if (showFreq) "%.1f".format(keyHz(k)) else null,
                                    emphasis = if (deg == 0) Color(0xFFFF8A80) else if (deg == 7) Color(0xFF82B1FF) else null,
                                    onDown = {
                                        engine.noteOn(k, keyHz(k))
                                        pressedKeys = pressedKeys + k
                                        info = describe(k)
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
    }

    // ---------------- Sa dialog (note + frequency) ----------------
    if (showSa) {
        var hzTxt by remember { mutableStateOf("%.2f".format(saHz)) }
        var pickPos by remember { mutableIntStateOf(saKey % 12) }
        var pickOct by remember { mutableIntStateOf(saKey / 12 + 1) }
        var noteMenu by remember { mutableStateOf(false) }
        var octMenu by remember { mutableStateOf(false) }
        val pickedKey = ((pickOct - 1) * 12 + pickPos).coerceAtMost(KEY_COUNT - 1)
        AlertDialog(
            onDismissRequest = { showSa = false },
            title = { Text("Choose Sa") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Which key is your Sa, and how many Hz is it?", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            OutlinedButton(onClick = { noteMenu = true }) { Text("Note ${westNames[pickPos]} ▾") }
                            DropdownMenu(expanded = noteMenu, onDismissRequest = { noteMenu = false }) {
                                for (p in 0 until 12) {
                                    DropdownMenuItem(text = { Text(westNames[p]) },
                                        onClick = { pickPos = p; noteMenu = false })
                                }
                            }
                        }
                        Box {
                            OutlinedButton(onClick = { octMenu = true }) { Text("Octave $pickOct ▾") }
                            DropdownMenu(expanded = octMenu, onDismissRequest = { octMenu = false }) {
                                for (o in 1..8) {
                                    DropdownMenuItem(text = { Text("$o") },
                                        onClick = { pickOct = o; octMenu = false })
                                }
                            }
                        }
                    }
                    OutlinedTextField(hzTxt, { hzTxt = it }, label = { Text("Sa frequency (Hz)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    Text("Sa will be on key ${keyName(pickedKey)}. Other keys follow your shruti ratios from there.",
                        fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val s = hzTxt.replace(',', '.').toDoubleOrNull()
                    if (s != null && s in 10.0..3000.0) saHz = s
                    saKey = pickedKey
                    info = "Sa = ${keyName(saKey)} at ${"%.2f".format(saHz)} Hz"
                    showSa = false
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { showSa = false }) { Text("Cancel") } }
        )
    }

    // ---------------- Settings: fades + tone ----------------
    if (showSettings) {
        var inTxt by remember { mutableStateOf(fadeIn.toString()) }
        var outTxt by remember { mutableStateOf(fadeOut.toString()) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Settings") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Key fade (seconds)", fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(inTxt, { v ->
                            inTxt = v
                            val d = v.replace(',', '.').toDoubleOrNull()
                            if (d != null && d in 0.0..10.0) fadeIn = d
                        }, label = { Text("Fade in") }, singleLine = true, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        OutlinedTextField(outTxt, { v ->
                            outTxt = v
                            val d = v.replace(',', '.').toDoubleOrNull()
                            if (d != null && d in 0.0..10.0) fadeOut = d
                        }, label = { Text("Fade out") }, singleLine = true, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    TextButton(onClick = {
                        fadeIn = 0.03; fadeOut = 0.05
                        inTxt = "0.03"; outTxt = "0.05"
                    }) { Text("Reset fades (0.03 / 0.05)") }

                    Text("Tone (drag; middle = 0 = normal)", fontWeight = FontWeight.Medium)
                    toneNames.forEachIndexed { i, nm ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(nm, modifier = Modifier.width(64.dp), fontSize = 13.sp)
                            Slider(
                                value = tone[i].toFloat(),
                                onValueChange = { tone[i] = it.roundToInt() },
                                valueRange = -10f..10f,
                                steps = 19,
                                modifier = Modifier.weight(1f)
                            )
                            Text(signed(tone[i]), modifier = Modifier.width(32.dp), fontSize = 13.sp)
                        }
                    }
                    TextButton(onClick = { for (i in 0 until 5) tone[i] = 0 }) { Text("Reset tone") }
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Done") } }
        )
    }

    // ---------------- Manual arrangement ----------------
    if (showEdit) {
        AlertDialog(
            onDismissRequest = { showEdit = false },
            title = { Text("Edit notes (Hz at your Sa octave)") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (i in 0 until 12) ManualRow(i, saHz, ratios, choices)
                }
            },
            confirmButton = { TextButton(onClick = { showEdit = false }) { Text("Done") } }
        )
    }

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
    } catch (_: Exception) {
        emptyList()
    }
}
