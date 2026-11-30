package com.example.myapplication.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AclsSound
import kotlinx.coroutines.delay

/**
 * HELP — bystander "panic mode". Designed for ANYONE (no medical training) who
 * has just watched someone collapse. Huge targets, minimal choices, one job:
 * get them calling for help and doing effective hands-only CPR in seconds.
 * Self-contained: drives its own 100/min metronome (audio + big visual + torch)
 * off the shared [AclsSound]. Works whether or not a code is running.
 */
@Composable
fun AclsHelpView(sound: AclsSound, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var cprActive by remember { mutableStateOf(false) }

    if (cprActive) {
        HandsOnlyCprCoach(sound = sound, onStop = { cprActive = false })
        return
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            "Bystander Emergency Help",
            fontSize = 22.sp, fontWeight = FontWeight.Black, color = Color(0xFFE11D48),
        )
        Text(
            "For anyone helping a collapsed person before the ambulance arrives. Follow the steps in order.",
            fontSize = 13.5.sp, color = Color(0xFFA6B3C5), lineHeight = 19.sp,
        )

        // ── Step 1: Call for help ──
        BigStep(number = "1", title = "Call for an ambulance now", accent = Color(0xFFE11D48)) {
            Text("Shout for help. Have someone call emergency services and find an AED (defibrillator).",
                fontSize = 14.sp, color = Color.White, lineHeight = 20.sp)
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFE11D48), RoundedCornerShape(14.dp))
                    .clickable {
                        // ACTION_DIAL opens the dialer pre-filled (never auto-calls).
                        // 112 is the unified emergency number across India, the EU and many regions.
                        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112"))) }
                    }
                    .padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Call, null, tint = Color.White, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(12.dp))
                Text("CALL 112", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
            }
            Text("Tap to open the dialer. Local ambulance may also be 108 or 911.",
                fontSize = 11.5.sp, color = Color(0xFFA6B3C5), modifier = Modifier.padding(top = 6.dp))
        }

        // ── Step 2: Check ──
        BigStep(number = "2", title = "Check the person", accent = Color(0xFFF59E0B)) {
            BulletLine("Tap their shoulders and shout — do they respond?")
            BulletLine("Look at the chest for 10 seconds — are they breathing normally? (Gasping is NOT normal breathing.)")
            BulletLine("If NO response and NOT breathing normally → start CPR now.")
        }

        // ── Step 3: CPR ──
        BigStep(number = "3", title = "Push hard and fast on the chest", accent = Color(0xFF10B981)) {
            BulletLine("Kneel beside them. Put the heel of one hand in the centre of the chest, other hand on top.")
            BulletLine("Push down hard — about 5 cm (2 inches) — and let the chest come all the way back up.")
            BulletLine("Keep going without stopping. The button below keeps your rhythm.")
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF10B981), RoundedCornerShape(14.dp))
                    .clickable { cprActive = true }
                    .padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Favorite, null, tint = Color.White, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(12.dp))
                Text("START HANDS-ONLY CPR", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
            }
        }

        // ── Step 4: AED ──
        BigStep(number = "4", title = "Use an AED as soon as it arrives", accent = Color(0xFF0EA5E9)) {
            BulletLine("Turn the AED on and follow its spoken instructions — it will tell you exactly what to do.")
            BulletLine("Stick the pads on the bare chest as shown on the pads.")
            BulletLine("Stand clear when it tells you, then keep doing CPR between shocks.")
            BulletLine("Do not stop CPR until the person wakes up or trained help takes over.")
        }
    }
}

@Composable
private fun HandsOnlyCprCoach(sound: AclsSound, onStop: () -> Unit) {
    // 100/min hands-only cadence with audible tick, big visual pulse, torch flash,
    // and a spoken "push" every 10th beat to keep a panicked rescuer on rhythm.
    val periodMs = 60_000L / 100
    DisposableEffect(Unit) {
        onDispose { sound.torchOff() }
    }
    LaunchedEffect(Unit) {
        sound.speak("Push hard and fast in the centre of the chest. Follow the beat.", true)
        var beat = 0
        while (true) {
            sound.metronomeTick(beat % 10 == 0)
            if (sound.hasTorch()) sound.flashPulse()
            if (beat % 30 == 0 && beat > 0) sound.speak("Keep pushing.", true)
            beat++
            delay(periodMs)
        }
    }

    val infinite = rememberInfiniteTransition(label = "cpr")
    val scale by infinite.animateFloat(
        initialValue = 1f, targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(periodMs.toInt(), easing = LinearEasing), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "cprScale",
    )

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0B1220)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("PUSH — 100 / min", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF10B981), letterSpacing = 2.sp)
        Spacer(Modifier.height(24.dp))
        Box(
            modifier = Modifier.size(240.dp).scale(scale).background(Color(0xFF10B981), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("PUSH", fontSize = 44.sp, fontWeight = FontWeight.Black, color = Color.White)
        }
        Spacer(Modifier.height(28.dp))
        Text(
            "Push hard, at least 5 cm deep, and let the chest come all the way back up between pushes.",
            fontSize = 15.sp, color = Color(0xFFE5EDF7), textAlign = TextAlign.Center, lineHeight = 21.sp,
        )
        Spacer(Modifier.height(28.dp))
        Box(
            modifier = Modifier
                .border(1.5.dp, Color(0xFFFB7185), RoundedCornerShape(12.dp))
                .clickable(onClick = onStop)
                .padding(horizontal = 28.dp, vertical = 14.dp),
        ) { Text("Stop / back to steps", color = Color(0xFFFB7185), fontSize = 15.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun BigStep(number: String, title: String, accent: Color, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF111827), RoundedCornerShape(16.dp))
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(34.dp).background(accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(number, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black) }
            Spacer(Modifier.width(12.dp))
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun BulletLine(text: String) {
    Row(modifier = Modifier.padding(bottom = 8.dp)) {
        Text("•  ", fontSize = 15.sp, color = Color(0xFFA6B3C5))
        Text(text, fontSize = 15.sp, color = Color(0xFFE5EDF7), lineHeight = 21.sp)
    }
}
