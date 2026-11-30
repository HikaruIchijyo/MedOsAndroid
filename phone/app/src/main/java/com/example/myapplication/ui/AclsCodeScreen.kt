package com.example.myapplication.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.AclsEngine
import com.example.myapplication.data.AclsCommand
import com.example.myapplication.data.AclsRescuerContext
import com.example.myapplication.data.AclsSound
import com.example.myapplication.data.AclsStore
import com.example.myapplication.data.AlgoNode
import com.example.myapplication.data.Algorithm
import com.example.myapplication.data.CPR_CYCLE_MS
import com.example.myapplication.data.CodeSession
import com.example.myapplication.data.CounterKey
import com.example.myapplication.data.EPI_DUE_MS
import com.example.myapplication.data.EPI_WINDOW_OPEN_MS
import com.example.myapplication.data.EventType
import com.example.myapplication.data.MedDose
import com.example.myapplication.data.NodeChoice
import com.example.myapplication.data.Outcome
import com.example.myapplication.data.PatientMode
import com.example.myapplication.ui.theme.appBg
import com.example.myapplication.ui.theme.appBorder
import com.example.myapplication.ui.theme.appOnBg
import com.example.myapplication.ui.theme.appSurface
import com.example.myapplication.ui.theme.appSurfaceVariant
import com.example.myapplication.ui.theme.appTextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pure coaching configuration. Values intentionally mirror the bundled adult and pediatric
 * algorithm text: adult bag-mask 30:2 / advanced-airway 1 breath every 6 seconds; pediatric
 * two-rescuer 15:2, one-rescuer 30:2 / advanced-airway 1 breath every 2–3 seconds.
 */
data class AclsCadenceConfig(
    val compressionsPerCycle: Int?,
    val breathsPerCycle: Int?,
    val ventilationIntervalMs: Long?,
    val rescuerSelectionRequired: Boolean = false,
)

object AclsCadence {
    fun forContext(
        mode: PatientMode,
        advancedAirway: Boolean,
        rescuerContext: AclsRescuerContext?,
    ): AclsCadenceConfig = when (mode) {
        PatientMode.ADULT -> if (advancedAirway) {
            AclsCadenceConfig(compressionsPerCycle = null, breathsPerCycle = null, ventilationIntervalMs = 6_000L)
        } else {
            AclsCadenceConfig(compressionsPerCycle = 30, breathsPerCycle = 2, ventilationIntervalMs = null)
        }
        PatientMode.PEDIATRIC -> if (advancedAirway) {
            // The bundled pediatric algorithm specifies a 2–3 second interval; coach at its midpoint.
            AclsCadenceConfig(compressionsPerCycle = null, breathsPerCycle = null, ventilationIntervalMs = 2_500L)
        } else when (rescuerContext) {
            AclsRescuerContext.ONE_RESCUER -> AclsCadenceConfig(30, 2, null)
            AclsRescuerContext.TWO_RESCUERS -> AclsCadenceConfig(15, 2, null)
            null -> AclsCadenceConfig(null, null, null, rescuerSelectionRequired = true)
        }
    }
}

internal enum class AclsNotificationPermissionState {
    AVAILABLE,
    REQUEST_REQUIRED,
    DENIED,
    SYSTEM_DISABLED,
    CHANNEL_BLOCKED,
    POST_FAILED,
}

internal object AclsNotificationPermissionPolicy {
    fun resolve(
        sdkInt: Int,
        granted: Boolean,
        requestCompleted: Boolean,
        notificationsEnabled: Boolean = true,
        channelImportance: Int? = null,
        postFailed: Boolean = false,
    ): AclsNotificationPermissionState = when {
        sdkInt >= 33 && !granted && !requestCompleted -> AclsNotificationPermissionState.REQUEST_REQUIRED
        sdkInt >= 33 && !granted -> AclsNotificationPermissionState.DENIED
        !notificationsEnabled -> AclsNotificationPermissionState.SYSTEM_DISABLED
        sdkInt >= 26 && channelImportance == android.app.NotificationManager.IMPORTANCE_NONE ->
            AclsNotificationPermissionState.CHANNEL_BLOCKED
        postFailed -> AclsNotificationPermissionState.POST_FAILED
        else -> AclsNotificationPermissionState.AVAILABLE
    }
}

internal object AclsNotificationRequestHistory {
    fun initial(storedCompleted: Boolean, permissionGranted: Boolean): Boolean =
        storedCompleted && !permissionGranted

    fun afterResult(granted: Boolean): Boolean = !granted
}

internal object AclsNotificationRequestStore {
    private const val PREFS = "acls_notification_state"
    private const val REQUEST_COMPLETED = "post_notifications_request_completed"

    fun wasCompleted(context: android.content.Context): Boolean =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(REQUEST_COMPLETED, false)

    fun recordResult(context: android.content.Context, granted: Boolean) {
        val editor = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
        if (AclsNotificationRequestHistory.afterResult(granted)) {
            editor.putBoolean(REQUEST_COMPLETED, true)
        } else {
            editor.remove(REQUEST_COMPLETED)
        }
        editor.apply()
    }

    fun clear(context: android.content.Context) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit()
            .remove(REQUEST_COMPLETED)
            .apply()
    }
}

@Composable
internal fun AclsNotificationStatusBanner(
    state: AclsNotificationPermissionState,
    modifier: Modifier = Modifier,
) {
    val message = when (state) {
        AclsNotificationPermissionState.AVAILABLE ->
            "Active notification available while this MedOS code screen remains active."
        AclsNotificationPermissionState.REQUEST_REQUIRED ->
            "Allow notifications for the active-code clock. Code timers continue if declined."
        AclsNotificationPermissionState.DENIED ->
            "Active notification unavailable (permission denied). Code timers still work while this MedOS code screen remains active."
        AclsNotificationPermissionState.SYSTEM_DISABLED ->
            "Active notification unavailable (notifications are disabled for MedOS). Code timers still work on this screen."
        AclsNotificationPermissionState.CHANNEL_BLOCKED ->
            "Active notification unavailable (the Active code channel is disabled). Code timers still work on this screen."
        AclsNotificationPermissionState.POST_FAILED ->
            "Active notification unavailable (Android could not post it). Code timers still work on this screen."
    }
    val tone = when (state) {
        AclsNotificationPermissionState.AVAILABLE -> Color(0xFF047857)
        AclsNotificationPermissionState.REQUEST_REQUIRED -> Color(0xFF0369A1)
        AclsNotificationPermissionState.DENIED -> Color(0xFFB45309)
        AclsNotificationPermissionState.SYSTEM_DISABLED,
        AclsNotificationPermissionState.CHANNEL_BLOCKED,
        AclsNotificationPermissionState.POST_FAILED,
        -> Color(0xFFB45309)
    }
    Text(
        text = message,
        modifier = modifier
            .fillMaxWidth()
            .testTag("acls-notification-status")
            .semantics { contentDescription = message }
            .background(tone.copy(alpha = 0.12f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        color = tone,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun AclsVoiceCommandGuidance(modifier: Modifier = Modifier) {
    val visibleMessage =
        "Voice logging: say “log …” or “record …” — for example, “log epinephrine” or “record nonshockable rhythm”."
    val accessibleMessage =
        "Voice logging requires commands beginning with log or record. Examples: log epinephrine; record nonshockable rhythm."
    Text(
        text = visibleMessage,
        modifier = modifier
            .fillMaxWidth()
            .testTag("acls-voice-command-guidance")
            .semantics { contentDescription = accessibleMessage }
            .background(Color(0xFF0EA5E9).copy(alpha = 0.14f))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        color = appOnBg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Every screen-originated state change passes through this gateway action. */
sealed interface AclsUiAction {
    data class Clinical(val command: AclsCommand) : AclsUiAction
    data class SetWeight(val weightKg: Double?) : AclsUiAction
    data object ClearWeight : AclsUiAction
    data class SetNotes(val notes: String) : AclsUiAction
    data class SetCompressionRate(val compressionsPerMin: Int?) : AclsUiAction
    data class SetRescuerContext(val rescuerContext: AclsRescuerContext) : AclsUiAction
    data class UpdateSettings(val update: (CodeSession) -> CodeSession) : AclsUiAction
}

data class AclsUiActionResult(
    val accepted: Boolean,
    val session: CodeSession,
    val message: String? = null,
)

/** Single production reducer seam; UI effects are invoked only from its accepted result. */
class AclsBedsideCoordinator(
    private val algorithm: Algorithm,
    private val onPersist: (CodeSession) -> Unit = {},
    private val onHistory: (CodeSession) -> Unit = {},
    private val onConfirmation: () -> Unit = {},
) {
    fun dispatch(session: CodeSession, action: AclsUiAction, nowElapsedMs: Long, nowWallMs: Long, confirmationRequested: Boolean = false): AclsUiActionResult {
        val result = AclsUiGateway.dispatch(session, algorithm, action, nowElapsedMs, nowWallMs)
        if (result.accepted) {
            if (result.session.endedAt == null) onPersist(result.session) else onHistory(result.session)
            if (confirmationRequested && action is AclsUiAction.Clinical && result.session.endedAt == null) onConfirmation()
        }
        return result
    }

    /** Voice tokens deliberately share the same guarded reducer and effect path as a bedside tap. */
    fun dispatchVoiceToken(
        session: CodeSession,
        token: String,
        nowElapsedMs: Long,
        nowWallMs: Long,
        confirmationRequested: Boolean = true,
    ): AclsUiActionResult? = AclsUiCommandMapper.forVoice(token, session, algorithm)?.let { command ->
        dispatch(session, AclsUiAction.Clinical(command), nowElapsedMs, nowWallMs, confirmationRequested)
    }
}

object AclsUiGateway {
    fun dispatch(
        session: CodeSession,
        algorithm: Algorithm,
        action: AclsUiAction,
        nowElapsedMs: Long,
        nowWallMs: Long,
    ): AclsUiActionResult {
        if (session.endedAt != null) return AclsUiActionResult(false, session, "This code session has ended.")
        return when (action) {
        is AclsUiAction.Clinical -> AclsEngine.dispatch(session, algorithm, action.command, nowElapsedMs, nowWallMs)
            .let { AclsUiActionResult(it.accepted, it.session, it.message) }
        is AclsUiAction.SetWeight -> {
            val valid = action.weightKg?.takeIf { it.isFinite() && it in 0.1..500.0 }
            if (valid != null) AclsUiActionResult(true, session.copy(weightKg = valid))
            else AclsUiActionResult(false, session, "Enter a valid pediatric weight between 0.1 and 500 kg.")
        }
        AclsUiAction.ClearWeight -> AclsUiActionResult(true, session.copy(weightKg = null))
        is AclsUiAction.SetNotes -> AclsUiActionResult(true, session.copy(notes = action.notes))
        is AclsUiAction.SetCompressionRate -> {
            val rate = action.compressionsPerMin
            if (rate != null && rate in 60..160) AclsUiActionResult(true, session.copy(compressionsPerMin = rate))
            else AclsUiActionResult(false, session, "Enter a compression rate from 60 to 160/min.")
        }
        is AclsUiAction.SetRescuerContext -> AclsUiActionResult(true, session.copy(rescuerContext = action.rescuerContext))
        is AclsUiAction.UpdateSettings -> AclsUiActionResult(true, action.update(session))
        }
    }
}

/** Owns cancellers for every coroutine effect started by the bedside screen. */
class AclsEffectRegistry {
    private val cancellers = linkedMapOf<String, () -> Unit>()
    var isCancelled: Boolean = false
        private set
    val activeCount: Int get() = cancellers.size

    fun track(key: String, cancel: () -> Unit) {
        if (isCancelled) return
        cancellers.remove(key)?.invoke()
        cancellers[key] = cancel
    }

    fun complete(key: String) {
        cancellers.remove(key)
    }

    fun cancelAll() {
        if (isCancelled) return
        isCancelled = true
        val active = cancellers.values.toList()
        cancellers.clear()
        active.forEach { it() }
    }
}

class AclsFanfareGate {
    private var consumed = false
    fun consume(): Boolean = if (consumed) false else true.also { consumed = true }
}

/** Maps every UI vocabulary to the reducer's canonical command vocabulary. */
object AclsUiCommandMapper {
    fun forMedication(medication: MedDose) = AclsCommand.GiveMedication(medication, route = "IV/IO")
    fun forChoice(choice: NodeChoice): AclsCommand = if (choice.to == "rosc") AclsCommand.Rosc else AclsCommand.Choose(choice)
    fun rosc(): AclsCommand = AclsCommand.Rosc

    fun forVoice(token: String, session: CodeSession, algorithm: Algorithm): AclsCommand? {
        fun medication(name: String) = algorithm.nodes.values.asSequence()
            .flatMap { it.meds.orEmpty().asSequence() }
            .firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.let(::forMedication)
        return when (token) {
            "epi" -> medication("Epinephrine")
            "amio" -> medication("Amiodarone")
            "lido" -> medication("Lidocaine")
            "bicarb" -> medication("Bicarbonate")
            "calcium" -> medication("Calcium")
            "mag" -> medication("Magnesium")
            "shock" -> AclsCommand.DeliverShock
            "cycle" -> AclsCommand.StartCprCycle
            "airway" -> AclsCommand.LogQuick(EventType.AIRWAY, "Intubation", CounterKey.AIRWAY, "Advanced airway placed")
            "access" -> AclsCommand.LogQuick(EventType.ACCESS, "IV/IO access", CounterKey.ACCESS)
            "compressor" -> AclsCommand.LogQuick(EventType.NOTE, "Switch compressor", CounterKey.COMPRESSOR, "Compressor rotated")
            "rhythm-shockable" -> AclsCommand.RhythmCheck("shockable (voice)")
            "rhythm-nonshockable" -> AclsCommand.RhythmCheck("nonshockable (voice)")
            else -> null
        }
    }

    fun weightRequirement(session: CodeSession, command: AclsCommand): String? {
        val invalidWeight = session.weightKg?.let { !it.isFinite() || it <= 0.0 } ?: true
        if (!invalidWeight || session.mode != PatientMode.PEDIATRIC) return null
        return when (command) {
            is AclsCommand.GiveMedication -> command.medication.dosePerKg?.let {
                "A valid patient weight is required for this pediatric medication."
            }
            AclsCommand.DeliverShock, is AclsCommand.DeliverShockAtEnergy ->
                "A valid patient weight is required for pediatric shock energy."
            else -> null
        }
    }
}

data class AclsPendingMedicationOverride(
    val command: AclsCommand.GiveMedication,
    val existingMedicationName: String,
)

sealed interface AclsMedicationRequestDecision {
    data class Dispatch(val command: AclsCommand.GiveMedication) : AclsMedicationRequestDecision
    data class ConfirmOverride(val pending: AclsPendingMedicationOverride) : AclsMedicationRequestDecision
}

/** Pure bedside guard for the mutually exclusive amiodarone/lidocaine choice. */
object AclsMedicationSafety {
    fun evaluate(
        session: CodeSession,
        command: AclsCommand.GiveMedication,
    ): AclsMedicationRequestDecision {
        if (command.overrideAcknowledged) return AclsMedicationRequestDecision.Dispatch(command)
        val requested = command.medication.name
        val alternative = when {
            requested.equals("Amiodarone", ignoreCase = true) -> "Lidocaine"
            requested.equals("Lidocaine", ignoreCase = true) -> "Amiodarone"
            else -> return AclsMedicationRequestDecision.Dispatch(command)
        }
        val alternativeLogged = session.events.any { event ->
            event.type == EventType.MED && event.label.equals(alternative, ignoreCase = true)
        }
        return if (alternativeLogged) {
            AclsMedicationRequestDecision.ConfirmOverride(
                AclsPendingMedicationOverride(command, alternative),
            )
        } else {
            AclsMedicationRequestDecision.Dispatch(command)
        }
    }

    fun confirm(pending: AclsPendingMedicationOverride): AclsCommand.GiveMedication =
        pending.command.copy(overrideAcknowledged = true)
}

/** The live quick-med controls; also mounted by instrumentation with a real coordinator. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AclsQuickMedicationControls(session: CodeSession, onQuickMed: (MedDose) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        QUICK_MEDS.forEach { medication ->
            QuickChip(
                "${medication.name} (${session.counters[medication.counter] ?: 0})",
                Icons.Filled.Medication,
                Color(0xFF10B981),
                testTag = when (medication.name) {
                    "Amiodarone" -> "medication-amiodarone"
                    "Lidocaine" -> "medication-lidocaine"
                    else -> null
                },
                contentDescription = "Log ${medication.name}",
            ) { onQuickMed(medication) }
        }
    }
}

@Composable
fun AclsPediatricWeightControl(algo: Algorithm, session: CodeSession, onEditWeight: () -> Unit) {
    Box(
        modifier = Modifier
            .border(1.dp, algo.accent, RoundedCornerShape(10.dp))
            .background(appSurface, RoundedCornerShape(10.dp))
            .testTag("pediatric-weight-control")
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = "Set patient weight"; role = Role.Button }
            .clickable(onClick = onEditWeight)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MonoLabel("Weight", appTextSecondary, 7.5.sp)
            Text(session.weightKg?.let { "${"%.0f".format(it)} kg" } ?: "set", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = algo.accent)
        }
    }
}

@Composable
fun AclsBottomRoscControl(armEnd: Outcome?, modifier: Modifier = Modifier, onRosc: () -> Unit) {
    Box(
        modifier = modifier
            .background(Color(0xFF10B981), RoundedCornerShape(10.dp))
            .testTag("bottom-rosc")
            .sizeIn(minHeight = 48.dp)
            .semantics { contentDescription = "Record ROSC"; role = Role.Button }
            .clickable(onClick = onRosc)
            .padding(horizontal = 15.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(if (armEnd == Outcome.ROSC) "Confirm ROSC" else "ROSC", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun AclsWeightDialog(weightKg: Double?, onSetWeight: (String) -> Unit, onDismiss: () -> Unit) {
    var weightText by remember(weightKg) { mutableStateOf(weightKg?.let { "%.0f".format(it) } ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Patient weight (kg)") },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = weightText,
                onValueChange = { weightText = it },
                label = { Text("Weight in kg") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                modifier = Modifier.testTag("pediatric-weight-input"),
            )
        },
        confirmButton = { TextButton(modifier = Modifier.testTag("pediatric-weight-set"), onClick = { onSetWeight(weightText) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Production-mounted clinical-control seam for instrumentation. Its actions are reducer actions,
 * never test-only callbacks; RunningContent renders the same medication, weight, and ROSC controls.
 */
@Composable
fun AclsBedsideControlHarness(
    algorithm: Algorithm,
    session: MutableState<CodeSession>,
    coordinator: AclsBedsideCoordinator,
) {
    var feedback by remember { mutableStateOf<String?>(null) }
    var showWeightDialog by remember { mutableStateOf(false) }
    var armEnd by remember { mutableStateOf<Outcome?>(null) }
    var pendingMedicationOverride by remember { mutableStateOf<AclsPendingMedicationOverride?>(null) }

    fun dispatch(action: AclsUiAction, confirmation: Boolean = false): Boolean {
        val current = session.value
        val result = coordinator.dispatch(current, action, 9_000L, 109_000L, confirmation)
        feedback = result.message
        if (result.accepted) session.value = result.session
        return result.accepted
    }

    fun requestMedication(medication: MedDose) {
        val command = AclsUiCommandMapper.forMedication(medication)
        AclsUiCommandMapper.weightRequirement(session.value, command)?.let {
            feedback = it
            showWeightDialog = true
            return
        }
        when (val decision = AclsMedicationSafety.evaluate(session.value, command)) {
            is AclsMedicationRequestDecision.Dispatch ->
                dispatch(AclsUiAction.Clinical(decision.command), confirmation = true)
            is AclsMedicationRequestDecision.ConfirmOverride -> pendingMedicationOverride = decision.pending
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        AclsQuickMedicationControls(session.value, ::requestMedication)
        if (session.value.mode == PatientMode.PEDIATRIC) {
            AclsPediatricWeightControl(algorithm, session.value) { showWeightDialog = true }
        }
        AclsWalkView(
            algo = algorithm,
            nodeId = session.value.currentNodeId,
            path = session.value.path,
            accent = algorithm.accent,
            weightKg = session.value.weightKg,
            onChoose = { choice -> dispatch(AclsUiAction.Clinical(AclsUiCommandMapper.forChoice(choice))) },
            onPrimary = {},
            onJump = {},
            onMed = ::requestMedication,
        )
        AclsBottomRoscControl(armEnd) {
            if (armEnd == Outcome.ROSC) {
                dispatch(AclsUiAction.Clinical(AclsUiCommandMapper.rosc()))
                armEnd = null
            } else armEnd = Outcome.ROSC
        }
        feedback?.let { Text(it, modifier = Modifier.testTag("command-feedback")) }
    }
    if (showWeightDialog) {
        AclsWeightDialog(session.value.weightKg, onSetWeight = { weightText ->
            val action = if (weightText.isBlank()) AclsUiAction.ClearWeight else AclsUiAction.SetWeight(weightText.toDoubleOrNull())
            if (dispatch(action)) showWeightDialog = false
        }, onDismiss = { showWeightDialog = false })
    }
    pendingMedicationOverride?.let { pending ->
        AclsMedicationOverrideDialog(
            pending = pending,
            onConfirm = {
                dispatch(AclsUiAction.Clinical(AclsMedicationSafety.confirm(pending)), confirmation = true)
                pendingMedicationOverride = null
            },
            onDismiss = { pendingMedicationOverride = null },
        )
    }
}

@Composable
private fun AclsMedicationOverrideDialog(
    pending: AclsPendingMedicationOverride,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val requested = pending.command.medication.name
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm antiarrhythmic override") },
        text = {
            Text(
                "${pending.existingMedicationName} is already logged. Confirm $requested as an intentional alternative. The code log will record an acknowledged override.",
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Confirm $requested") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep ${pending.existingMedicationName}") } },
    )
}

fun formatClinicalEvent(event: com.example.myapplication.data.CodeEvent): String {
    val data = event.clinicalData
    val structured = buildList {
        data?.amount?.let { amount -> add("${"%.2f".format(java.util.Locale.US, amount).trimEnd('0').trimEnd('.')} ${data.unit.orEmpty()}".trim()) }
        data?.energyJ?.let { energy -> add("${"%.2f".format(java.util.Locale.US, energy).trimEnd('0').trimEnd('.')} J") }
        data?.energyJPerKg?.let { energyPerKg -> add("${"%.2f".format(java.util.Locale.US, energyPerKg).trimEnd('0').trimEnd('.')} J/kg") }
        data?.route?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    val documentation = when {
        structured.isNotEmpty() -> structured.joinToString(" · ")
        event.type == EventType.SHOCK -> "Energy not documented"
        else -> null
    }
    return listOfNotNull(event.label, documentation, event.detail).distinct().joinToString(" — ")
}

@Composable
fun AclsAdultShockEnergyDialog(
    onLogEnergy: (Double) -> Unit,
    onLogWithoutEnergy: () -> Unit,
    onDismiss: () -> Unit,
) {
    var energyText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Document delivered shock energy") },
        text = {
            Column {
                Text("Enter the actual delivered joules, or log the shock without energy documentation.", fontSize = 12.5.sp, color = appTextSecondary)
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = energyText, onValueChange = { energyText = it.filter { char -> char.isDigit() || char == '.' } },
                    label = { Text("Delivered energy (J)") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("adult-shock-energy"),
                )
                error?.let { Text(it, color = Color(0xFFE11D48), fontSize = 12.sp) }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.testTag("adult-log-energy"), onClick = {
            energyText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }?.let(onLogEnergy)
                ?: run { error = "Enter a finite positive shock energy." }
        }) { Text("Log energy") } },
        dismissButton = { Row {
            TextButton(modifier = Modifier.testTag("adult-log-without-energy"), onClick = onLogWithoutEnergy) { Text("Log without energy") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        } },
    )
}

/**
 * Runs one algorithm. Cardiac arrest runs in full code mode (sticky timer
 * bar, quick-med drawer, voice + chime reminders, event log, End/ROSC flow);
 * the other three algorithms run the same walkable UI without the code
 * chrome. Mirrors components/acls/CodeScreen.tsx.
 */
@Composable
fun AclsAlgorithmScreen(
    algo: Algorithm,
    onBack: () -> Unit,
    onOpenAlgo: (String) -> Unit,
    onRunningStateChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (algo.codeMode) {
        AclsCodeModeScreen(algo, onBack, onOpenAlgo, onRunningStateChange, modifier)
    } else {
        AclsReferenceModeScreen(algo, onBack, onOpenAlgo, modifier)
    }
}

/* ── Shared header ──────────────────────────────────────────────── */

@Composable
private fun AclsHeader(algo: Algorithm, onBack: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.dp, Color.Transparent)
            .background(appBg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "Back from ${algo.title}"; role = Role.Button }
                .border(1.dp, appBorder, RoundedCornerShape(9.dp))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = appTextSecondary, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(algo.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = appOnBg)
            MonoLabel(algo.guideline, appTextSecondary, 8.5.sp)
        }
        trailing?.invoke()
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(appBorder))
}

@Composable
private fun ViewToggle(view: String, onChange: (String) -> Unit, showPoster: Boolean = false) {
    // Three views: Walk (step-by-step), Map (the real AHA chart image), HELP
    // (bystander panic mode). The old hand-drawn flowchart is retired — the
    // poster image IS the map. HELP is red so it stands out.
    val modes = buildList {
        add(Triple("walk", "Walk", Color(0xFF0EA5E9)))
        if (showPoster) add(Triple("poster", "Map", Color(0xFF0EA5E9)))
        add(Triple("help", "HELP", Color(0xFFE11D48)))
    }
    Row(
        modifier = Modifier.border(1.dp, appBorder, RoundedCornerShape(999.dp)).background(appSurface, RoundedCornerShape(999.dp)),
    ) {
        modes.forEach { (v, label, sel) ->
            val selected = view == v
            Box(
                modifier = Modifier
                    .sizeIn(minHeight = 48.dp)
                    .semantics { contentDescription = "$label view"; role = Role.Button }
                    .clickable { onChange(v) }
                    .background(if (selected) sel else Color.Transparent, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else if (v == "help") Color(0xFFFB7185) else appTextSecondary)
            }
        }
    }
}

/** Poster view — the real AHA/AAP reference chart image, if bundled on-device. */
@Composable
private fun AclsPosterView(algo: Algorithm, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val file = remember(algo.id) { com.example.myapplication.data.DatabaseManager.getAclsImageFile(context, algo.id) }
    if (file == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No poster image bundled for this algorithm.", fontSize = 13.sp, color = appTextSecondary)
        }
        return
    }
    val html = """
        <div style="text-align:center;padding:0">
          <img src="file://${file.absolutePath}" style="max-width:100%;height:auto;border-radius:8px;">
        </div>
    """.trimIndent()
    MedOSWebView(
        htmlContent = html,
        baseUrl = "file://${file.parentFile?.absolutePath}/",
        accentColor = "#${Integer.toHexString(algo.accent.toArgb()).takeLast(6)}",
        sourceClass = "reader",
        onTermClicked = {},
        onLinkClicked = {},
        modifier = modifier.fillMaxSize(),
    )
}

/* ── Reference mode (no code engine) ────────────────────────────── */

@Composable
private fun AclsReferenceModeScreen(algo: Algorithm, onBack: () -> Unit, onOpenAlgo: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var view by remember(algo.id) { mutableStateOf("walk") }
    var nodeId by remember(algo.id) { mutableStateOf(algo.entry) }
    var path by remember(algo.id) { mutableStateOf(listOf(algo.entry)) }
    val posterAvailable = remember(algo.id) { com.example.myapplication.data.DatabaseManager.getAclsImageFile(context, algo.id) != null }
    // HELP mode needs a sound engine for the hands-only CPR coach.
    val sound = remember { AclsSound(context) }
    DisposableEffect(Unit) { onDispose { sound.release() } }

    fun go(id: String) {
        nodeId = id
        path = path + id
        view = "walk"
    }

    Column(modifier = modifier.fillMaxSize()) {
        AclsHeader(algo, onBack) { ViewToggle(view, { view = it }, posterAvailable) }
        when (view) {
            "poster" ->
                // MedOSWebView owns its own pinch-zoom/pan — give it an unwrapped box.
                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    AclsPosterView(algo = algo, modifier = Modifier.fillMaxSize())
                }
            "help" -> Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                AclsHelpView(sound = sound, modifier = Modifier.fillMaxSize())
            }
            else -> Box(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                Column {
                    AclsWalkView(
                        algo = algo, nodeId = nodeId, path = path, accent = algo.accent,
                        onChoose = { c -> go(c.to) },
                        onPrimary = { n -> n.next?.let(::go) },
                        onJump = ::go,
                    )
                    if (algo.id == "post-arrest" && algo.nodes[nodeId]?.kind == com.example.myapplication.data.NodeKind.OUTCOME) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .border(1.dp, appBorder, RoundedCornerShape(10.dp))
                                .clickable { onOpenAlgo("cardiac-arrest") }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Favorite, null, tint = Color(0xFFE11D48), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Re-arrest? Open Cardiac Arrest", fontSize = 12.5.sp, color = appTextSecondary)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    AclsRefSections(algo.id)
                }
            }
        }
    }
}

/* ── Full code mode ─────────────────────────────────────────────── */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ObserveAclsNotificationResume(onResume: () -> Unit) {
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val refresh by androidx.compose.runtime.rememberUpdatedState(onResume)
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

@Composable
private fun AclsCodeModeScreen(
    algo: Algorithm,
    onBack: () -> Unit,
    onOpenAlgo: (String) -> Unit,
    onRunningStateChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sound = remember { AclsSound(context) }
    DisposableEffect(Unit) { onDispose { sound.release() } }

    fun runtimeNotificationPermissionGranted(): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    val initiallyGranted = remember(context) { runtimeNotificationPermissionGranted() }
    val initialPlatformAvailability = remember(context) {
        com.example.myapplication.data.AclsCodePosture.notificationAvailability(context)
    }
    var notificationGranted by remember(context) { mutableStateOf(initiallyGranted) }
    var notificationRequestCompleted by remember(context) {
        mutableStateOf(
            AclsNotificationRequestHistory.initial(
                storedCompleted = AclsNotificationRequestStore.wasCompleted(context),
                permissionGranted = initiallyGranted,
            ),
        )
    }
    var notificationsEnabled by remember(context) {
        mutableStateOf(initialPlatformAvailability.notificationsEnabled)
    }
    var notificationChannelImportance by remember(context) {
        mutableStateOf(initialPlatformAvailability.channelImportance)
    }
    var notificationPostFailed by remember(context) { mutableStateOf(false) }

    fun refreshNotificationAvailability() {
        val granted = runtimeNotificationPermissionGranted()
        notificationGranted = granted
        notificationRequestCompleted = AclsNotificationRequestHistory.initial(
            storedCompleted = AclsNotificationRequestStore.wasCompleted(context),
            permissionGranted = granted,
        )
        if (granted) AclsNotificationRequestStore.clear(context)
        val platform = com.example.myapplication.data.AclsCodePosture.notificationAvailability(context)
        notificationsEnabled = platform.notificationsEnabled
        notificationChannelImportance = platform.channelImportance
        notificationPostFailed = false
    }

    val notificationPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationGranted = granted
        notificationRequestCompleted = AclsNotificationRequestHistory.afterResult(granted)
        AclsNotificationRequestStore.recordResult(context, granted)
        val platform = com.example.myapplication.data.AclsCodePosture.notificationAvailability(context)
        notificationsEnabled = platform.notificationsEnabled
        notificationChannelImportance = platform.channelImportance
        notificationPostFailed = false
    }
    ObserveAclsNotificationResume { refreshNotificationAvailability() }
    val notificationPermissionState = AclsNotificationPermissionPolicy.resolve(
        sdkInt = android.os.Build.VERSION.SDK_INT,
        granted = notificationGranted,
        requestCompleted = notificationRequestCompleted,
        notificationsEnabled = notificationsEnabled,
        channelImportance = notificationChannelImportance,
        postFailed = notificationPostFailed,
    )

    var session by remember(algo.id) { mutableStateOf(AclsStore.loadActive(context, algo.id)) }
    var hasSavedSession by remember(algo.id) { mutableStateOf(false) }
    var view by remember { mutableStateOf("walk") }
    var showLog by remember { mutableStateOf(false) }
    var showCauses by remember { mutableStateOf(false) }
    var drawerOpen by remember { mutableStateOf(false) }
    var armEnd by remember { mutableStateOf<Outcome?>(null) }
    var showNoteDialog by remember { mutableStateOf(false) }
    var showWeightDialog by remember { mutableStateOf(false) }
    var showRateDialog by remember { mutableStateOf(false) }  // metronome BPM
    var showAdultShockDialog by remember { mutableStateOf(false) }
    var showLeaveConfirmation by remember { mutableStateOf(false) }
    var pendingShockAdvanceTo by remember { mutableStateOf<String?>(null) }
    var pendingMedicationOverride by remember { mutableStateOf<AclsPendingMedicationOverride?>(null) }
    var pulseCheck by remember { mutableStateOf(false) }   // 10-s pulse-check countdown overlay
    var pulseLeft by remember { mutableStateOf(10) }
    var commandFeedback by remember(algo.id) { mutableStateOf<String?>(null) }
    var effects by remember(algo.id) { mutableStateOf(AclsEffectRegistry()) }
    var fanfareGate by remember(algo.id) { mutableStateOf(AclsFanfareGate()) }
    // Voice-command logging: pending command routed through state so the handler
    // can use the current session/actions.
    var pendingVoiceCmd by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val voiceLogger = remember {
        com.example.myapplication.data.AclsVoiceLogger(context, onCommand = { token ->
            pendingVoiceCmd = token to System.currentTimeMillis()
        })
    }
    DisposableEffect(Unit) {
        onDispose {
            onRunningStateChange(false)
            effects.cancelAll()
            voiceLogger.stop()
            sound.stopSpeaking()
            sound.torchOff()
        }
    }
    var nowElapsed by remember(session?.id) {
        val rawNow = SystemClock.elapsedRealtime()
        mutableStateOf(session?.let { AclsEngine.logicalNow(it, rawNow) } ?: rawNow)
    }
    val posterAvailable = remember(algo.id) { com.example.myapplication.data.DatabaseManager.getAclsImageFile(context, algo.id) != null }

    fun launchOwnedEffect(key: String, block: suspend () -> Unit): Job {
        val owner = effects
        val job = scope.launch {
            try { block() } finally { owner.complete(key) }
        }
        owner.track(key) { job.cancel() }
        return job
    }

    /** The only route from a bedside control to a session mutation. */
    fun dispatchAction(action: AclsUiAction, audibleConfirmation: String? = null): Boolean {
        val current = session ?: return false
        if (current.endedAt != null) return false
        val wallNow = System.currentTimeMillis()
        val coordinator = AclsBedsideCoordinator(
            algorithm = algo,
            onPersist = { accepted -> AclsStore.saveActive(context, accepted) },
            onHistory = { terminal ->
                pulseCheck = false
                effects.cancelAll()
                effects = AclsEffectRegistry()
                voiceLogger.stop()
                sound.stopSpeaking()
                sound.torchOff()
                AclsStore.pushHistory(context, terminal)
                AclsStore.clearActive(context)
                if (terminal.outcome == Outcome.ROSC && terminal.soundOn && fanfareGate.consume()) {
                    launchOwnedEffect("rosc-fanfare") { sound.fanfare() }
                }
            },
            onConfirmation = { if (current.soundOn) launchOwnedEffect("confirmation") { sound.chime() } },
        )
        val result = coordinator.dispatch(
            session = current, action = action,
            nowElapsedMs = AclsEngine.logicalNow(current, SystemClock.elapsedRealtime()),
            nowWallMs = wallNow,
            confirmationRequested = audibleConfirmation != null,
        )
        if (!result.accepted) {
            if (action !is AclsUiAction.Clinical) session = result.session
            commandFeedback = result.message ?: "This action was not recorded."
            return false
        }
        session = result.session
        val clinical = action is AclsUiAction.Clinical
        commandFeedback = if (clinical) result.session.events.lastOrNull()?.let(::formatClinicalEvent) ?: "Action recorded." else null
        if (clinical && result.session.endedAt == null && audibleConfirmation != null && current.soundOn) {
            sound.speak(audibleConfirmation, current.voiceOn)
        }
        return true
    }

    val micPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) dispatchAction(AclsUiAction.UpdateSettings { it.copy(voiceLogOn = true) })
    }

    fun requestShock(advanceTo: String? = null) {
        val current = session ?: return
        if (current.mode == PatientMode.ADULT) {
            pendingShockAdvanceTo = advanceTo
            showAdultShockDialog = true
            return
        }
        val command = AclsCommand.DeliverShock
        AclsUiCommandMapper.weightRequirement(current, command)?.let {
            commandFeedback = it
            showWeightDialog = true
            return
        }
        val energyPerKg = algo.nodes[current.currentNodeId]?.shockEnergyJPerKg
        val energy = energyPerKg?.let { perKg -> current.weightKg?.let { perKg * it } }
        if (energy != null) commandFeedback = "Pediatric shock energy: ${"%.1f".format(energy)} J (${energyPerKg} J/kg)."
        if (dispatchAction(AclsUiAction.Clinical(command), "Shock logged.")) {
            advanceTo?.let { dispatchAction(AclsUiAction.Clinical(AclsCommand.Advance(it))) }
        }
    }

    fun requestMedication(command: AclsCommand, confirmation: String): Boolean {
        val current = session ?: return false
        AclsUiCommandMapper.weightRequirement(current, command)?.let {
            commandFeedback = it
            showWeightDialog = true
            return false
        }
        val medicationCommand = command as? AclsCommand.GiveMedication
            ?: return dispatchAction(AclsUiAction.Clinical(command), confirmation)
        return when (val decision = AclsMedicationSafety.evaluate(current, medicationCommand)) {
            is AclsMedicationRequestDecision.Dispatch ->
                dispatchAction(AclsUiAction.Clinical(decision.command), confirmation)
            is AclsMedicationRequestDecision.ConfirmOverride -> {
                pendingMedicationOverride = decision.pending
                false
            }
        }
    }

    fun beginCode() {
        effects.cancelAll()
        effects = AclsEffectRegistry()
        fanfareGate = AclsFanfareGate()
        val candidate = AclsEngine.start(
            algo,
            nowElapsedMs = SystemClock.elapsedRealtime(),
            nowWallMs = System.currentTimeMillis(),
        )
        if (AclsStore.saveActive(context, candidate)) {
            session = candidate
            hasSavedSession = false
        } else {
            commandFeedback = "Another code is still active. Resume or discard it from the ACLS hub."
            onBack()
        }
    }

    // Master 500ms tick.
    LaunchedEffect(session?.id, session?.endedAt) {
        while (session?.endedAt == null && session != null) {
            delay(500)
            val rawNow = SystemClock.elapsedRealtime()
            nowElapsed = session?.let { AclsEngine.logicalNow(it, rawNow) } ?: rawNow
        }
    }

    val s = session
    val running = s != null && s.endedAt == null
    LaunchedEffect(running) { onRunningStateChange(running) }
    LaunchedEffect(running, notificationPermissionState) {
        if (running && notificationPermissionState == AclsNotificationPermissionState.REQUEST_REQUIRED) {
            notificationPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!running || notificationPermissionState != AclsNotificationPermissionState.AVAILABLE) {
            com.example.myapplication.data.AclsCodePosture.cancel(context)
        }
    }
    val requestBack: () -> Unit = {
        if (running) showLeaveConfirmation = true else onBack()
    }
    BackHandler { requestBack() }

    // While this code composition owns the screen, keep it awake and apply the
    // reversible best-effort audio/DnD posture. Leaving restores device posture.
    val rootView = LocalView.current
    DisposableEffect(running) {
        rootView.keepScreenOn = running
        if (running) com.example.myapplication.data.AclsCodePosture.enter(context)
        onDispose {
            rootView.keepScreenOn = false
            com.example.myapplication.data.AclsCodePosture.restore(context)
        }
    }

    // Narrate each walk step aloud on entry (eyes-free guided mode).
    LaunchedEffect(s?.currentNodeId, running) {
        val cur = session ?: return@LaunchedEffect
        if (!running || !cur.narrateOn || !cur.voiceOn) return@LaunchedEffect
        val node = algo.nodes[cur.currentNodeId] ?: return@LaunchedEffect
        val spoken = when {
            node.question != null -> "${node.title}. ${node.question}"
            else -> node.title
        }
        sound.speak(spoken, true)
    }
    val sessionElapsedMs = s?.let { AclsEngine.transcriptElapsedMs(it, nowElapsed) } ?: 0L
    val cprElapsed = if (running && s?.cprStartedElapsedMs != null) {
        (nowElapsed - s.cprStartedElapsedMs).coerceAtLeast(0L)
    } else null
    val cprRemaining = cprElapsed?.let { CPR_CYCLE_MS - it }
    val cprDue = cprRemaining != null && cprRemaining <= 0
    val lastEpiElapsedMs = s?.events?.lastOrNull { it.type == EventType.MED && it.label == "Epinephrine" }?.elapsedMs
    val sinceEpi = if (running && lastEpiElapsedMs != null) (nowElapsed - lastEpiElapsedMs).coerceAtLeast(0L) else null
    val epiState = when {
        sinceEpi == null -> "none"
        sinceEpi >= EPI_DUE_MS -> "due"
        sinceEpi >= EPI_WINDOW_OPEN_MS -> "window"
        else -> "fresh"
    }

    // Edge-triggered reminders.
    val firedKeys = remember(s?.id) { mutableSetOf<String>() }
    LaunchedEffect(nowElapsed) {
        val cur = session ?: return@LaunchedEffect
        if (cur.endedAt != null) return@LaunchedEffect
        fun fire(key: String, action: () -> Unit) {
            if (firedKeys.contains(key)) return
            firedKeys.add(key)
            action()
        }
        // A defibrillator on scene (user-toggleable) gates the charge/shock prompts;
        // epiReminderOn gates the epinephrine prompts. Both default ON.
        val shockable = (algo.id == "cardiac-arrest" || algo.id == "pediatric-cardiac-arrest") && cur.defibAvailable
        cur.cprStartedElapsedMs?.let { anchor ->
            val rem = CPR_CYCLE_MS - (nowElapsed - anchor).coerceAtLeast(0L)
            // Pre-emptive: ~15 s before the rhythm check, prep the team — charge the
            // defibrillator (during compressions) and rotate compressor.
            if (rem in 1..15_000L) fire("cpr:$anchor:warn") {
                if (cur.soundOn) launchOwnedEffect("reminder-chime") { sound.chime() }
                val msg = if (shockable)
                    "Fifteen seconds. Charge the defibrillator. Switch compressors. Prepare for rhythm check."
                else
                    "Fifteen seconds. Switch compressors. Prepare for rhythm check."
                sound.speak(msg, cur.soundOn && cur.voiceOn)
            }
            if (rem <= 0) fire("cpr:$anchor:due") {
                if (cur.soundOn) launchOwnedEffect("reminder-alarm") { sound.alarm() }
                sound.speak("Two minutes. Check rhythm.", cur.soundOn && cur.voiceOn)
                dispatchAction(AclsUiAction.Clinical(AclsCommand.Reminder("2-minute cycle complete — rhythm check")))
            }
        }
        if (cur.epiReminderOn) cur.events.lastOrNull { it.type == EventType.MED && it.label == "Epinephrine" }?.let { event ->
            val anchor = event.elapsedMs
            val since = (nowElapsed - event.elapsedMs).coerceAtLeast(0L)
            // Pre-emptive: at 2:30 (30 s before the 3-min window), draw up the next epi.
            if (since in 150_000L until EPI_WINDOW_OPEN_MS) fire("epi:$anchor:predraw") {
                if (cur.soundOn) launchOwnedEffect("epi-predraw-chime") { sound.chime() }
                sound.speak("Draw up epinephrine — due in thirty seconds.", cur.soundOn && cur.voiceOn)
            }
            if (since in EPI_WINDOW_OPEN_MS until EPI_DUE_MS) fire("epi:$anchor:window") {
                if (cur.soundOn) launchOwnedEffect("epi-window-chime") { sound.chime() }
                sound.speak("Epinephrine window open.", cur.soundOn && cur.voiceOn)
            }
            if (since >= EPI_DUE_MS) fire("epi:$anchor:due") {
                if (cur.soundOn) launchOwnedEffect("epi-due-alarm") { sound.alarm() }
                sound.speak("Epinephrine due.", cur.soundOn && cur.voiceOn)
                dispatchAction(AclsUiAction.Clinical(AclsCommand.Reminder("Epinephrine due (> 5 min since last dose)")))
            }
        }
        val shocks = cur.counters[CounterKey.SHOCK] ?: 0
        val antiarr = (cur.counters[CounterKey.AMIO] ?: 0) + (cur.counters[CounterKey.LIDO] ?: 0)
        if (shocks >= 3 && antiarr == 0) fire("antiarr:${cur.id}") {
            if (cur.soundOn) launchOwnedEffect("antiarrhythmic-chime") { sound.chime() }
            sound.speak("Consider amiodarone or lidocaine.", cur.soundOn && cur.voiceOn)
            dispatchAction(AclsUiAction.Clinical(AclsCommand.Reminder("Refractory VF/pVT — consider amiodarone or lidocaine")))
        }
    }

    // CPR metronome is driven by the pure mode/airway/rescuer cadence configuration.
    val hasAirway = (s?.counters?.get(CounterKey.AIRWAY) ?: 0) > 0
    val rescuerContext = s?.rescuerContext
    val cadence = AclsCadence.forContext(s?.mode ?: PatientMode.ADULT, hasAirway, rescuerContext)
    val rate = s?.compressionsPerMin ?: 100
    val flashOn = s?.flashMetronomeOn == true && sound.hasTorch()
    val metronomeActive = running && s?.metronomeOn == true && s.soundOn && s.cprStartedElapsedMs != null &&
        !pulseCheck && !cadence.rescuerSelectionRequired
    DisposableEffect(metronomeActive, cadence, rate, flashOn) {
        if (!metronomeActive) return@DisposableEffect onDispose {}
        val job = launchOwnedEffect("metronome") {
            val period = (60_000L / rate.coerceIn(60, 160))
            val ventEvery = cadence.ventilationIntervalMs?.let { (it / period).toInt().coerceAtLeast(1) }
            var beat = 0
            while (true) {
                if (ventEvery != null) {
                    if (beat > 0 && beat % ventEvery == 0) sound.ventTone() else sound.metronomeTick(beat % 10 == 0)
                    if (flashOn) launchOwnedEffect("metronome-flash") { sound.flashPulse() }
                    beat++
                    delay(period)
                } else {
                    sound.metronomeTick(beat % 10 == 0)
                    if (flashOn) launchOwnedEffect("metronome-flash") { sound.flashPulse() }
                    beat++
                    delay(period)
                    if (beat % cadence.compressionsPerCycle!! == 0) {
                        sound.speak("${cadence.breathsPerCycle} breaths.", session?.voiceOn == true)
                        repeat(cadence.breathsPerCycle!!) {
                            sound.breathCue()
                            delay(1400)
                        }
                    }
                }
            }
        }
        onDispose { job.cancel(); effects.complete("metronome") }
    }

    // Composition-owned notification: it is posted only while this code screen is
    // active and permission is available. This is not a foreground service.
    LaunchedEffect(nowElapsed, running, notificationPermissionState) {
        val cur = session
        if (running && cur != null && notificationPermissionState == AclsNotificationPermissionState.AVAILABLE) {
            val elapsed = AclsEngine.transcriptElapsedMs(cur, nowElapsed)
            val cprLine = cprRemaining?.let {
                if (it >= 0) "CPR ${AclsEngine.fmtClock(it)} left" else "Rhythm check due"
            } ?: "Code running"
            val posted = com.example.myapplication.data.AclsCodePosture.update(
                context, algo.short, AclsEngine.fmtClock(elapsed),
                "$cprLine · EPI ${cur.counters[CounterKey.EPI] ?: 0} · ⚡ ${cur.counters[CounterKey.SHOCK] ?: 0}",
            )
            if (!posted) {
                val platform = com.example.myapplication.data.AclsCodePosture.notificationAvailability(context)
                notificationsEnabled = platform.notificationsEnabled
                notificationChannelImportance = platform.channelImportance
                notificationPostFailed = platform.notificationsEnabled &&
                    platform.channelImportance != android.app.NotificationManager.IMPORTANCE_NONE
            }
        }
    }

    // 10-second pulse-check countdown (hard cap on the hands-off pause).
    DisposableEffect(pulseCheck, running) {
        if (!pulseCheck || !running) return@DisposableEffect onDispose {}
        val job = launchOwnedEffect("pulse-check") {
            pulseLeft = 10
            while (pulseLeft > 0) {
                if (session?.soundOn == true) sound.countdownTick()
                delay(1000)
                pulseLeft--
            }
            if (session?.endedAt != null) return@launchOwnedEffect
            if (session?.soundOn == true) launchOwnedEffect("pulse-alarm") { sound.alarm() }
            sound.speak("Resume compressions.", session?.soundOn == true && session?.voiceOn == true)
            dispatchAction(AclsUiAction.Clinical(AclsCommand.LogQuick(EventType.PULSE, "Pulse check", CounterKey.PULSE, "10-second check")))
            pulseCheck = false
        }
        onDispose { job.cancel(); effects.complete("pulse-check") }
    }

    // Voice-command logging: start/stop the recognizer with the toggle.
    val voiceLogActive = running && s?.voiceLogOn == true
    LaunchedEffect(voiceLogActive) {
        if (voiceLogActive) voiceLogger.start() else voiceLogger.stop()
    }
    // Route each recognized command through the same mapper and guarded dispatcher as taps.
    LaunchedEffect(pendingVoiceCmd) {
        val cmd = pendingVoiceCmd?.first ?: return@LaunchedEffect
        if (cmd == "pulse") pulseCheck = running
        else if (cmd == "shock") requestShock()
        else AclsUiCommandMapper.forVoice(cmd, session ?: return@LaunchedEffect, algo)?.let {
            if (it is AclsCommand.GiveMedication) requestMedication(it, "$cmd logged.") else dispatchAction(AclsUiAction.Clinical(it), "$cmd logged.")
        }
        pendingVoiceCmd = null
    }

    val onChoose: (NodeChoice) -> Unit = { c -> dispatchAction(AclsUiAction.Clinical(AclsUiCommandMapper.forChoice(c))) }
    val onPrimary: (AlgoNode) -> Unit = { n ->
        if (n.primaryEvent == "shock") {
            requestShock(n.next)
        } else {
            n.next?.let { dispatchAction(AclsUiAction.Clinical(AclsCommand.Advance(it))) }
        }
    }
    val onJump: (String) -> Unit = { id -> if (dispatchAction(AclsUiAction.Clinical(AclsCommand.Jump(id)))) view = "walk" }
    val onMed: (MedDose) -> Unit = { m -> requestMedication(AclsUiCommandMapper.forMedication(m), "${m.name} logged.") }

    fun armThen(which: Outcome) {
        if (armEnd == which) {
            dispatchAction(AclsUiAction.Clinical(if (which == Outcome.ROSC) AclsUiCommandMapper.rosc() else AclsCommand.End()))
            armEnd = null
        } else {
            armEnd = which
            launchOwnedEffect("terminal-arm") { delay(3200); if (armEnd == which) armEnd = null }
        }
    }

    val headerTrailing: (@Composable () -> Unit)? = if (s != null) {
        {
            Row(
                modifier = Modifier
                    .sizeIn(minHeight = 48.dp)
                    .semantics { contentDescription = "Open code log"; role = Role.Button }
                    .border(1.dp, appBorder, RoundedCornerShape(9.dp))
                    .clickable { showLog = true }
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Receipt, null, tint = appTextSecondary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text("LOG (${s.events.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = appTextSecondary)
            }
        }
    } else null

    Column(modifier = modifier.fillMaxSize()) {
        AclsHeader(algo, requestBack, trailing = headerTrailing)

        when {
            s == null -> NotStartedContent(
                algo = algo, hasSaved = hasSavedSession,
                onResume = {
                    val saved = AclsStore.loadActive(context, algo.id)
                    if (saved != null) session = saved
                    hasSavedSession = false
                },
                onDiscard = { AclsStore.clearActive(context); hasSavedSession = false },
                onStart = ::beginCode,
                onStartMap = { beginCode(); view = "map" },
            )

            s.endedAt != null -> EndedSummary(
                algo = algo, session = s,
                onViewLog = { showLog = true },
                onNewCode = ::beginCode,
                onContinuePostArrest = { onOpenAlgo("post-arrest") },
            )

            else -> RunningContent(
                algo = algo, session = s, sound = sound, view = view, onViewChange = { view = it }, posterAvailable = posterAvailable,
                notificationPermissionState = notificationPermissionState,
                cprRemaining = cprRemaining, cprDue = cprDue, epiState = epiState,
                sessionElapsedMs = sessionElapsedMs, sinceEpiMs = sinceEpi,
                drawerOpen = drawerOpen, onToggleDrawer = { drawerOpen = !drawerOpen },
                onChoose = onChoose, onPrimary = onPrimary, onJump = onJump, onMed = onMed,
                onNewCprCycle = { dispatchAction(AclsUiAction.Clinical(AclsCommand.StartCprCycle), "New CPR cycle started.") },
                onLogShock = { requestShock() },
                onLogEpi = {
                    AclsUiCommandMapper.forVoice("epi", s, algo)?.let { requestMedication(it, "Epinephrine logged.") }
                },
                onOpenCauses = { showCauses = true },
                onPulseCheck = { pulseCheck = true },
                onEditWeight = { showWeightDialog = true },
                onQuickMed = { m -> requestMedication(AclsUiCommandMapper.forMedication(m), "${m.name} logged.") },
                onQuickEvent = { type, label, counter, detail -> dispatchAction(AclsUiAction.Clinical(AclsCommand.LogQuick(type, label, counter, detail)), "$label logged.") },
                onNote = { showNoteDialog = true },
                onToggleSound = { dispatchAction(AclsUiAction.UpdateSettings { it.copy(soundOn = !it.soundOn) }) },
                onToggleVoice = { dispatchAction(AclsUiAction.UpdateSettings { it.copy(voiceOn = !it.voiceOn) }) },
                onToggleMetronome = { dispatchAction(AclsUiAction.UpdateSettings { it.copy(metronomeOn = !it.metronomeOn) }) },
                onEditMetronomeRate = { showRateDialog = true },
                onToggleNarrate = { dispatchAction(AclsUiAction.UpdateSettings { it.copy(narrateOn = !it.narrateOn) }) },
                onToggleFlash = { dispatchAction(AclsUiAction.UpdateSettings { it.copy(flashMetronomeOn = !it.flashMetronomeOn) }) },
                onToggleDefib = { dispatchAction(AclsUiAction.UpdateSettings { it.copy(defibAvailable = !it.defibAvailable) }) },
                onToggleEpiReminder = { dispatchAction(AclsUiAction.UpdateSettings { it.copy(epiReminderOn = !it.epiReminderOn) }) },
                    rescuerContext = rescuerContext,
                    onToggleRescuerContext = {
                    val next = if (session?.rescuerContext == AclsRescuerContext.ONE_RESCUER) {
                        AclsRescuerContext.TWO_RESCUERS
                    } else {
                        AclsRescuerContext.ONE_RESCUER
                    }
                    dispatchAction(AclsUiAction.SetRescuerContext(next))
                },
                commandFeedback = commandFeedback,
                onToggleVoiceLog = {
                    if (!s.voiceLogOn) {
                        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                            context, android.Manifest.permission.RECORD_AUDIO
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (granted) dispatchAction(AclsUiAction.UpdateSettings { it.copy(voiceLogOn = true) })
                        else micPermLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    } else dispatchAction(AclsUiAction.UpdateSettings { it.copy(voiceLogOn = false) })
                },
                armEnd = armEnd,
                onRosc = { armThen(Outcome.ROSC) },
                onEnd = { armThen(Outcome.ENDED) },
            )
        }
    }

    if (showLog && s != null) {
        AclsLogSheet(
            session = s, algoTitle = algo.title, onDismiss = { showLog = false },
            onNotesChange = { n -> dispatchAction(AclsUiAction.SetNotes(n)) },
            onReset = if (s.endedAt == null) ({
                AclsStore.clearActive(context)
                session = null
                showLog = false
            }) else null,
        )
    }
    if (showLeaveConfirmation && running) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirmation = false },
            title = { Text("Leave running code?") },
            text = {
                Text(
                    "The active session remains saved; leaving does not end or discard it. " +
                        "Audible reminders, voice logging, the metronome, and the active notification stop until you resume.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLeaveConfirmation = false
                    onBack()
                }) { Text("Leave and keep active") }
            },
            dismissButton = { TextButton(onClick = { showLeaveConfirmation = false }) { Text("Stay in code") } },
        )
    }
    if (showCauses && s != null) {
        AclsCausesSheet(
            causes = s.causes,
            onToggle = { id, label -> dispatchAction(AclsUiAction.Clinical(AclsCommand.ToggleCause(id, label))) },
            onDismiss = { showCauses = false },
            pediatric = algo.id == "pediatric-cardiac-arrest",
        )
    }
    if (pulseCheck) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { pulseCheck = false }) {
            Column(
                modifier = Modifier
                    .background(Color(0xFF0B1220), RoundedCornerShape(20.dp))
                    .border(2.dp, Color(0xFFF59E0B), RoundedCornerShape(20.dp))
                    .padding(horizontal = 40.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("PULSE CHECK", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF59E0B), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, letterSpacing = 2.sp)
                Spacer(Modifier.height(8.dp))
                Text("$pulseLeft", fontSize = 72.sp, fontWeight = FontWeight.Black, color = Color.White, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                Text("seconds — keep it under 10", fontSize = 12.sp, color = Color(0xFFA6B3C5))
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier.background(Color(0xFF10B981), RoundedCornerShape(10.dp)).clickable { pulseCheck = false }.padding(horizontal = 22.dp, vertical = 11.dp),
                ) { Text("Resume CPR now", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            }
        }
    }
    if (showWeightDialog && s != null) {
        AclsWeightDialog(s.weightKg, onSetWeight = { weightText ->
            val action = if (weightText.isBlank()) AclsUiAction.ClearWeight else AclsUiAction.SetWeight(weightText.toDoubleOrNull())
            if (dispatchAction(action)) showWeightDialog = false
        }, onDismiss = { showWeightDialog = false })
    }
    if (showAdultShockDialog && s?.mode == PatientMode.ADULT) {
        AclsAdultShockEnergyDialog(
            onLogEnergy = { value ->
                if (dispatchAction(AclsUiAction.Clinical(AclsCommand.DeliverShockAtEnergy(value)), "Shock logged.")) {
                    val advance = pendingShockAdvanceTo
                    showAdultShockDialog = false
                    pendingShockAdvanceTo = null
                    advance?.let { dispatchAction(AclsUiAction.Clinical(AclsCommand.Advance(it))) }
                }
            },
            onLogWithoutEnergy = {
                if (dispatchAction(AclsUiAction.Clinical(AclsCommand.DeliverShock), "Shock logged.")) {
                    val advance = pendingShockAdvanceTo
                    showAdultShockDialog = false
                    pendingShockAdvanceTo = null
                    advance?.let { dispatchAction(AclsUiAction.Clinical(AclsCommand.Advance(it))) }
                }
            },
            onDismiss = { showAdultShockDialog = false; pendingShockAdvanceTo = null },
        )
    }
    pendingMedicationOverride?.let { pending ->
        AclsMedicationOverrideDialog(
            pending = pending,
            onConfirm = {
                val requested = pending.command.medication.name
                if (dispatchAction(AclsUiAction.Clinical(AclsMedicationSafety.confirm(pending)), "$requested logged.")) {
                    pendingMedicationOverride = null
                }
            },
            onDismiss = { pendingMedicationOverride = null },
        )
    }
    if (showRateDialog && s != null) {
        var rateText by remember { mutableStateOf(s.compressionsPerMin.toString()) }
        AlertDialog(
            onDismissRequest = { showRateDialog = false },
            title = { Text("Compression rate (per min)") },
            text = {
                Column {
                    Text("2025 target is 100–120/min. Set any value; default 100.", fontSize = 12.5.sp, color = appTextSecondary)
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = rateText, onValueChange = { rateText = it.filter { c -> c.isDigit() } },
                        label = { Text("beats/min") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (dispatchAction(AclsUiAction.SetCompressionRate(rateText.toIntOrNull()))) showRateDialog = false
                }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { showRateDialog = false }) { Text("Cancel") } },
        )
    }
    if (showNoteDialog) {
        var noteText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text("Log a note") },
            text = {
                androidx.compose.material3.OutlinedTextField(value = noteText, onValueChange = { noteText = it }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = {
                    if (noteText.isNotBlank()) dispatchAction(AclsUiAction.Clinical(AclsCommand.LogQuick(EventType.NOTE, noteText.trim())))
                    showNoteDialog = false
                }) { Text("Log") }
            },
            dismissButton = { TextButton(onClick = { showNoteDialog = false }) { Text("Cancel") } },
        )
    }
}

/* ── Not started ────────────────────────────────────────────────── */

@Composable
private fun NotStartedContent(
    algo: Algorithm, hasSaved: Boolean,
    onResume: () -> Unit, onDiscard: () -> Unit, onStart: () -> Unit, onStartMap: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (hasSaved) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(appSurface, RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.History, null, tint = Color(0xFFF59E0B), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("A code is still running", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = appOnBg)
                    Text("This session was left mid-code — the clocks kept counting.", fontSize = 11.5.sp, color = appTextSecondary)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier.background(Color(0xFFF59E0B), RoundedCornerShape(9.dp)).clickable(onClick = onResume).padding(horizontal = 13.dp, vertical = 8.dp),
                ) { Text("Resume", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier.border(1.dp, appBorder, RoundedCornerShape(9.dp)).clickable(onClick = onDiscard).padding(horizontal = 11.dp, vertical = 8.dp),
                ) { Text("Discard", color = appTextSecondary, fontSize = 12.5.sp) }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFE11D48), Color(0xFFBE123C))), RoundedCornerShape(18.dp))
                .clickable(onClick = onStart)
                .padding(vertical = 28.dp, horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Favorite, null, tint = Color.White, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
                Text("START CODE", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Starts the master clock, first CPR cycle, and voice reminders",
                color = Color.White.copy(alpha = 0.92f), fontSize = 12.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }

        Text(
            "During the code: the top bar keeps the CPR 2-minute cycle and the epinephrine 3–5 minute window; every " +
                "tap is timestamped into the code log. Walk mode guides you step by step — map mode shows the whole " +
                "chart. Voice prompts announce rhythm checks and due medications.",
            fontSize = 13.sp, color = appTextSecondary, lineHeight = 19.sp,
            modifier = Modifier.fillMaxWidth().background(appSurface, RoundedCornerShape(12.dp)).padding(14.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, appBorder, RoundedCornerShape(10.dp))
                .clickable(onClick = onStartMap)
                .padding(12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Start on the full-chart view instead", fontSize = 13.sp, color = appTextSecondary)
        }

        AclsRefSections(algo.id)
    }
}

/* ── Ended — summary ────────────────────────────────────────────── */

@Composable
private fun EndedSummary(algo: Algorithm, session: CodeSession, onViewLog: () -> Unit, onNewCode: () -> Unit, onContinuePostArrest: () -> Unit) {
    val rosc = session.outcome == Outcome.ROSC
    val c = session.counters
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(appSurface, RoundedCornerShape(14.dp))
                .padding(top = 3.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(if (rosc) Color(0xFF10B981) else appTextSecondary))
            Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    if (rosc) Icons.Filled.Favorite else Icons.Filled.StopCircle, null,
                    tint = if (rosc) Color(0xFF10B981) else appTextSecondary, modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(if (rosc) "ROSC achieved" else "Resuscitation ended", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = appOnBg)
                Text("Total code time ${AclsEngine.fmtClock(session.events.lastOrNull()?.t ?: 0L)}", fontSize = 13.sp, color = appTextSecondary)
                Spacer(Modifier.height(14.dp))
                val stats = listOf(
                    "CPR cycles" to (c[CounterKey.CPR] ?: 0), "Shocks" to (c[CounterKey.SHOCK] ?: 0),
                    "Epi" to (c[CounterKey.EPI] ?: 0), "Amio" to (c[CounterKey.AMIO] ?: 0),
                    "Lido" to (c[CounterKey.LIDO] ?: 0), "Causes ✓" to session.causes.values.count { it },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stats.take(3).forEach { (label, v) -> StatChip(label, v) }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stats.drop(3).forEach { (label, v) -> StatChip(label, v) }
                }
            }
        }

        // Debrief quality metrics — computed from the event log.
        val m = remember(session.id, session.endedAt) { AclsEngine.metrics(session) }
        Column(
            modifier = Modifier.fillMaxWidth().background(appSurface, RoundedCornerShape(14.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            MonoLabel("Quality metrics", appTextSecondary)
            MetricRow("Time to first shock", m.firstShockMs?.let(AclsEngine::fmtClock) ?: "—")
            MetricRow("Time to first epinephrine", m.firstEpiMs?.let(AclsEngine::fmtClock) ?: "—")
            MetricRow(
                "Epi intervals in 3–5 min window",
                m.epiCompliance?.let { "${(it * 100).toInt()}% of ${m.epiIntervals.size}" } ?: "—",
                good = m.epiCompliance?.let { it >= 0.8 },
            )
            MetricRow("Mean CPR cycle length", m.meanCycleMs?.let(AclsEngine::fmtClock) ?: "—")
        }

        // SBAR handoff — copy or share the generated paragraph.
        val ctx = LocalContext.current
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        var sbarCopied by remember { mutableStateOf(false) }
        Column(
            modifier = Modifier.fillMaxWidth().background(appSurface, RoundedCornerShape(14.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonoLabel("SBAR handoff", appTextSecondary)
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier.border(1.dp, appBorder, RoundedCornerShape(8.dp)).clickable {
                        clip.setText(androidx.compose.ui.text.AnnotatedString(AclsEngine.buildSbar(session, algo.title)))
                        sbarCopied = true
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
                ) { Text(if (sbarCopied) "Copied" else "Copy", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (sbarCopied) Color(0xFF10B981) else appTextSecondary) }
                Spacer(Modifier.width(7.dp))
                Box(
                    modifier = Modifier.border(1.dp, appBorder, RoundedCornerShape(8.dp)).clickable {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, AclsEngine.buildSbar(session, algo.title))
                        }
                        ctx.startActivity(android.content.Intent.createChooser(send, "Share handoff"))
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
                ) { Text("Share", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = appTextSecondary) }
            }
            Text(
                remember(session.id, session.endedAt) { AclsEngine.buildSbar(session, algo.title) },
                fontSize = 12.5.sp, color = appTextSecondary, lineHeight = 18.sp,
            )
        }

        if (rosc) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF10B981), RoundedCornerShape(12.dp))
                    .clickable(onClick = onContinuePostArrest)
                    .padding(vertical = 15.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Continue → Post-Cardiac Arrest Care", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                modifier = Modifier.weight(1f).border(1.dp, appBorder, RoundedCornerShape(10.dp)).clickable(onClick = onViewLog).padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Receipt, null, tint = appOnBg, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("View / export log (${session.events.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = appOnBg)
            }
            Row(
                modifier = Modifier.weight(1f).border(1.dp, appBorder, RoundedCornerShape(10.dp)).clickable(onClick = onNewCode).padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Restore, null, tint = appOnBg, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("New code", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = appOnBg)
            }
        }
    }
}

@Composable
private fun StatChip(label: String, value: Int) {
    Column(
        modifier = Modifier.background(appSurfaceVariant, RoundedCornerShape(10.dp)).padding(horizontal = 13.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value.toString(), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = appOnBg)
        MonoLabel(label, appTextSecondary, 8.5.sp)
    }
}

@Composable
private fun MetricRow(label: String, value: String, good: Boolean? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = appTextSecondary, modifier = Modifier.weight(1f))
        Text(
            value, fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            color = when (good) { true -> Color(0xFF10B981); false -> Color(0xFFF59E0B); null -> appOnBg },
        )
    }
}

/* ── Running ────────────────────────────────────────────────────── */

private val QUICK_MEDS = listOf(
    MedDose("Amiodarone", "300 mg → 150 mg IV/IO", CounterKey.AMIO),
    MedDose("Lidocaine", "1–1.5 mg/kg → 0.5–0.75 mg/kg", CounterKey.LIDO),
    MedDose("Magnesium", "1–2 g IV/IO (torsades)", CounterKey.MAG),
    MedDose("Bicarbonate", "1 mEq/kg (specific indications)", CounterKey.BICARB),
    MedDose("Calcium", "CaCl2 1 g (hyperK/CCB toxicity)", CounterKey.CALCIUM),
    MedDose("Naloxone", "2 mg IN / 0.4 mg IV", CounterKey.NALOXONE),
)

private data class QuickEvent(val label: String, val type: EventType, val counter: CounterKey, val detail: String? = null)
private val QUICK_EVENTS = listOf(
    QuickEvent("Intubation", EventType.AIRWAY, CounterKey.AIRWAY, "Advanced airway placed — confirm with waveform capnography"),
    QuickEvent("IV/IO access", EventType.ACCESS, CounterKey.ACCESS),
    QuickEvent("Switch compressor", EventType.NOTE, CounterKey.COMPRESSOR, "Compressor rotated"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunningContent(
    algo: Algorithm, session: CodeSession, sound: AclsSound, view: String, onViewChange: (String) -> Unit, posterAvailable: Boolean,
    notificationPermissionState: AclsNotificationPermissionState,
    cprRemaining: Long?, cprDue: Boolean, epiState: String, sessionElapsedMs: Long, sinceEpiMs: Long?,
    drawerOpen: Boolean, onToggleDrawer: () -> Unit,
    onChoose: (NodeChoice) -> Unit, onPrimary: (AlgoNode) -> Unit, onJump: (String) -> Unit, onMed: (MedDose) -> Unit,
    onNewCprCycle: () -> Unit, onLogShock: () -> Unit, onLogEpi: () -> Unit, onOpenCauses: () -> Unit,
    onPulseCheck: () -> Unit, onEditWeight: () -> Unit,
    onQuickMed: (MedDose) -> Unit, onQuickEvent: (EventType, String, CounterKey?, String?) -> Unit, onNote: () -> Unit,
    onToggleSound: () -> Unit, onToggleVoice: () -> Unit, onToggleMetronome: () -> Unit, onEditMetronomeRate: () -> Unit,
    onToggleNarrate: () -> Unit, onToggleFlash: () -> Unit, onToggleDefib: () -> Unit, onToggleEpiReminder: () -> Unit,
    onToggleVoiceLog: () -> Unit, rescuerContext: AclsRescuerContext?, onToggleRescuerContext: () -> Unit,
    commandFeedback: String?,
    armEnd: Outcome?, onRosc: () -> Unit, onEnd: () -> Unit,
) {
    val causesDone = session.causes.values.count { it }
    val pediatric = algo.id == "pediatric-cardiac-arrest"

    Column(modifier = Modifier.fillMaxWidth()) {
        AclsNotificationStatusBanner(notificationPermissionState)
        if (session.voiceLogOn) AclsVoiceCommandGuidance()

        // Timer bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(appSurfaceVariant)
                .border(0.dp, Color.Transparent)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = if (drawerOpen) "Close quick actions" else "Open quick actions"; role = Role.Button }
                    .border(1.dp, appBorder, RoundedCornerShape(10.dp))
                    .background(if (drawerOpen) Color(0xFF0EA5E9) else appSurface, RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleDrawer),
                contentAlignment = Alignment.Center,
            ) { Icon(if (drawerOpen) Icons.Filled.Remove else Icons.Filled.Add, null, tint = if (drawerOpen) Color.White else appTextSecondary) }

            TimerChip(
                label = "CPR ${session.counters[CounterKey.CPR] ?: 0}", icon = Icons.Filled.Timer,
                value = cprRemaining?.let { if (it >= 0) AclsEngine.fmtClock(it) else "+${AclsEngine.fmtClock(-it)}" } ?: "—:—",
                tone = if (cprDue) "danger" else if (cprRemaining != null && cprRemaining < 15_000) "warn" else "ok",
                onClick = onNewCprCycle,
            )
            TimerChip(
                label = "EPI ${session.counters[CounterKey.EPI] ?: 0}", icon = Icons.Filled.Medication,
                value = sinceEpiMs?.let(AclsEngine::fmtClock) ?: "—:—",
                tone = if (epiState == "due") "danger" else if (epiState == "window") "warn" else "ok",
                onClick = onLogEpi,
            )
            TimerChip(
                label = "SHOCK", icon = Icons.Filled.Bolt, value = "${session.counters[CounterKey.SHOCK] ?: 0}",
                tone = "shock", onClick = onLogShock,
            )
            val causesTotal = com.example.myapplication.data.AclsReference.REVERSIBLE_CAUSES.count { !it.pediatricOnly || pediatric }
            Box(
                modifier = Modifier
                    .sizeIn(minHeight = 48.dp)
                    .semantics { contentDescription = "Open reversible causes"; role = Role.Button }
                    .border(1.dp, appBorder, RoundedCornerShape(10.dp))
                    .background(appSurface, RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenCauses)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    MonoLabel("H's & T's", appTextSecondary, 7.5.sp)
                    Text("$causesDone/$causesTotal", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (causesDone > 0) Color(0xFF10B981) else appOnBg)
                }
            }
            // Pulse-check timer — hard 10-second cap on the hands-off pause.
            Box(
                modifier = Modifier
                    .sizeIn(minHeight = 48.dp)
                    .semantics { contentDescription = "Start 10 second pulse check"; role = Role.Button }
                    .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(10.dp))
                    .background(appSurface, RoundedCornerShape(10.dp))
                    .clickable(onClick = onPulseCheck)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    MonoLabel("Pulse", Color(0xFFB45309), 7.5.sp)
                    Text("10s", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB45309))
                }
            }
            // Patient weight — drives computed pediatric doses.
            if (pediatric) {
                AclsPediatricWeightControl(algo, session, onEditWeight)
            }
        }

        if (drawerOpen) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().background(appSurfaceVariant).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                AclsQuickMedicationControls(session, onQuickMed)
                QUICK_EVENTS.forEach { q ->
                    QuickChip("${q.label} (${session.counters[q.counter] ?: 0})", Icons.Filled.EditNote, Color(0xFF6366F1)) {
                        onQuickEvent(q.type, q.label, q.counter, q.detail)
                    }
                }
                QuickChip("Note…", Icons.Filled.EditNote, appTextSecondary, dashed = true, onClick = onNote)
                // Availability + coaching settings (each an on/off pill).
                SettingChip("Defib on scene", session.defibAvailable, onToggleDefib)
                SettingChip("Epi reminders", session.epiReminderOn, onToggleEpiReminder)
                SettingChip("Flash metronome", session.flashMetronomeOn, onToggleFlash)
                SettingChip("Voice logging", session.voiceLogOn, onToggleVoiceLog)
                if (pediatric) SettingChip(
                    when (rescuerContext) {
                        AclsRescuerContext.TWO_RESCUERS -> "2 rescuers"
                        AclsRescuerContext.ONE_RESCUER -> "1 rescuer"
                        null -> "Select rescuers"
                    },
                    rescuerContext == AclsRescuerContext.TWO_RESCUERS,
                    onToggleRescuerContext,
                )
                QuickChip("Rate ${session.compressionsPerMin}/min", Icons.Filled.Timer, Color(0xFF0EA5E9), onClick = onEditMetronomeRate)
            }
        }

        commandFeedback?.let { feedback ->
            Text(
                feedback,
                modifier = Modifier.fillMaxWidth().background(appSurfaceVariant).padding(horizontal = 14.dp, vertical = 7.dp),
                fontSize = 12.sp,
                color = if (feedback.startsWith("A valid") || feedback.startsWith("Amiodarone") || feedback.startsWith("Shock delivery")) Color(0xFFE11D48) else appTextSecondary,
            )
        }

        // Content
        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.Center) {
            ViewToggle(view, onViewChange, posterAvailable)
        }
        when (view) {
            "poster" ->
                // MedOSWebView owns its own pinch-zoom/pan — give it an unwrapped box.
                Box(modifier = Modifier.weight(1f).fillMaxSize().padding(top = 12.dp)) {
                    AclsPosterView(algo = algo, modifier = Modifier.fillMaxSize())
                }
            "help" -> Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                AclsHelpView(sound = sound, modifier = Modifier.fillMaxSize())
            }
            else -> Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                AclsWalkView(
                    algo = algo, nodeId = session.currentNodeId, path = session.path, accent = algo.accent, cprDue = cprDue,
                    weightKg = session.weightKg,
                    onChoose = onChoose, onPrimary = onPrimary, onJump = onJump, onMed = onMed,
                )
                Spacer(Modifier.height(16.dp))
                AclsRefSections(algo.id)
            }
        }

        AclsCodeBottomBar(
            session = session,
            sessionElapsedMs = sessionElapsedMs,
            armEnd = armEnd,
            onToggleSound = onToggleSound,
            onToggleVoice = onToggleVoice,
            onToggleNarrate = onToggleNarrate,
            onToggleMetronome = onToggleMetronome,
            onEditMetronomeRate = onEditMetronomeRate,
            onToggleVoiceLog = onToggleVoiceLog,
            onRosc = onRosc,
            onEnd = onEnd,
        )
    }
}

/** Exact production bottom bar, exposed so constrained accessibility tests exercise the real layout. */
@Composable
fun AclsCodeBottomBar(
    session: CodeSession,
    sessionElapsedMs: Long,
    armEnd: Outcome?,
    onToggleSound: () -> Unit,
    onToggleVoice: () -> Unit,
    onToggleNarrate: () -> Unit,
    onToggleMetronome: () -> Unit,
    onEditMetronomeRate: () -> Unit,
    onToggleVoiceLog: () -> Unit,
    onRosc: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag("acls-bottom-bar")
            .background(appSurfaceVariant)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        val compact = maxWidth < 560.dp
        if (compact) {
            Column {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        AclsEngine.fmtClock(sessionElapsedMs),
                        modifier = Modifier.testTag("code-clock"),
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = appOnBg,
                    )
                    Spacer(Modifier.weight(1f))
                    if (session.voiceLogOn) {
                        ToggleIcon(
                            true,
                            Icons.Filled.Mic,
                            "Turn voice logging off. Commands must start with log or record.",
                            onToggleVoiceLog,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToggleIcon(session.soundOn, if (session.soundOn) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff, if (session.soundOn) "Turn sound off" else "Turn sound on", onToggleSound)
                    ToggleIcon(session.voiceOn, Icons.Filled.RecordVoiceOver, if (session.voiceOn) "Turn voice prompts off" else "Turn voice prompts on", onToggleVoice)
                    ToggleIcon(session.narrateOn, Icons.AutoMirrored.Filled.MenuBook, if (session.narrateOn) "Turn step narration off" else "Turn step narration on", onToggleNarrate)
                    ToggleIcon(session.metronomeOn, Icons.Filled.Timer, if (session.metronomeOn) "Turn metronome off" else "Turn metronome on", onToggleMetronome, onLongClick = onEditMetronomeRate)
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AclsBottomRoscControl(armEnd, modifier = Modifier.weight(1f), onRosc = onRosc)
                    AclsEndControl(armEnd, onEnd, modifier = Modifier.weight(1f))
                }
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ToggleIcon(session.soundOn, if (session.soundOn) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff, if (session.soundOn) "Turn sound off" else "Turn sound on", onToggleSound)
                Spacer(Modifier.width(6.dp))
                ToggleIcon(session.voiceOn, Icons.Filled.RecordVoiceOver, if (session.voiceOn) "Turn voice prompts off" else "Turn voice prompts on", onToggleVoice)
                Spacer(Modifier.width(6.dp))
                ToggleIcon(session.narrateOn, Icons.AutoMirrored.Filled.MenuBook, if (session.narrateOn) "Turn step narration off" else "Turn step narration on", onToggleNarrate)
                Spacer(Modifier.width(6.dp))
                ToggleIcon(session.metronomeOn, Icons.Filled.Timer, if (session.metronomeOn) "Turn metronome off" else "Turn metronome on", onToggleMetronome, onLongClick = onEditMetronomeRate)
                if (session.voiceLogOn) {
                    Spacer(Modifier.width(6.dp))
                    ToggleIcon(
                        true,
                        Icons.Filled.Mic,
                        "Turn voice logging off. Commands must start with log or record.",
                        onToggleVoiceLog,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    AclsEngine.fmtClock(sessionElapsedMs),
                    modifier = Modifier.testTag("code-clock"),
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = appOnBg,
                )
                Spacer(Modifier.weight(1f))
                AclsBottomRoscControl(armEnd, onRosc = onRosc)
                Spacer(Modifier.width(8.dp))
                AclsEndControl(armEnd, onEnd)
            }
        }
    }
}

@Composable
private fun AclsEndControl(armEnd: Outcome?, onEnd: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .testTag("bottom-end")
            .sizeIn(minHeight = 48.dp)
            .semantics { contentDescription = "End resuscitation"; role = Role.Button }
            .border(1.dp, appBorder, RoundedCornerShape(10.dp))
            .background(if (armEnd == Outcome.ENDED) Color(0xFFE11D48) else appSurface, RoundedCornerShape(10.dp))
            .clickable(onClick = onEnd)
            .padding(horizontal = 15.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (armEnd == Outcome.ENDED) "Confirm end" else "End",
            color = if (armEnd == Outcome.ENDED) Color.White else appTextSecondary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun QuickChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    dashed: Boolean = false,
    testTag: String? = null,
    contentDescription: String = label,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .border(1.dp, if (dashed) appBorder else appBorder, RoundedCornerShape(9.dp))
            .background(appSurface, RoundedCornerShape(9.dp))
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .sizeIn(minHeight = 48.dp)
            .semantics { this.contentDescription = contentDescription; role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = appOnBg)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToggleIcon(
    on: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .semantics {
                contentDescription = description
                stateDescription = if (on) "On" else "Off"
                role = Role.Switch
            }
            .border(1.dp, if (on) Color(0xFF0EA5E9) else appBorder, RoundedCornerShape(9.dp))
            .background(if (on) Color(0xFF0EA5E9).copy(alpha = 0.14f) else appSurface, RoundedCornerShape(9.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (on) Color(0xFF0EA5E9) else appTextSecondary, modifier = Modifier.size(16.dp)) }
}

@Composable
private fun SettingChip(label: String, on: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .border(1.dp, if (on) Color(0xFF0EA5E9) else appBorder, RoundedCornerShape(9.dp))
            .background(if (on) Color(0xFF0EA5E9).copy(alpha = 0.14f) else appSurface, RoundedCornerShape(9.dp))
            .sizeIn(minHeight = 48.dp)
            .semantics {
                contentDescription = label
                stateDescription = if (on) "On" else "Off"
                role = Role.Switch
            }
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(9.dp).background(if (on) Color(0xFF10B981) else appTextSecondary, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = appOnBg)
    }
}

@Composable
private fun TimerChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, tone: String, onClick: () -> Unit) {
    val (bg, border, text) = when (tone) {
        "warn" -> Triple(Color(0xFFF59E0B).copy(alpha = 0.14f), Color(0xFFF59E0B), Color(0xFFB45309))
        "danger" -> Triple(Color(0xFFE11D48).copy(alpha = 0.14f), Color(0xFFE11D48), Color(0xFFBE123C))
        "shock" -> Triple(appSurface, Color(0xFFE11D48).copy(alpha = 0.55f), Color(0xFFBE123C))
        else -> Triple(appSurface, appBorder, appOnBg)
    }
    val infinite = rememberInfiniteTransition(label = "chip")
    val blink by infinite.animateFloat(1f, 0.5f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "chipBlink")
    val animatedBorder = if (tone == "danger") border.copy(alpha = blink) else border

    Column(
        modifier = Modifier
            .sizeIn(minHeight = 48.dp)
            .semantics { contentDescription = "$label, $value"; role = Role.Button }
            .border(1.5.dp, animatedBorder, RoundedCornerShape(10.dp))
            .background(bg, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = text, modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(3.dp))
            MonoLabel(label, text, 9.sp)
        }
        Text(value, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = text)
    }
}
