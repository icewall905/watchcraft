package org.watchcraft.android.ui.web

import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.watchcraft.android.R
import org.watchcraft.android.app.AppContainer
import org.watchcraft.android.app.HubApp
import org.watchcraft.android.app.Settings
import org.watchcraft.android.ui.theme.HubShapes
import org.watchcraft.android.ui.theme.HubTheme

/*
 * T-206 (second half) — the server setup screen.
 *
 * Ported from `MainActivity.showSetup()` (`MainActivity.java:139-197`) with `checkServer()` behind it
 * (`MainActivity.java:200-224`). Inventory, with the Java's line numbers:
 *
 *   1. Screen entry: `root.removeAllViews()` + a scroll view holding a centred, 24 dp padded form whose width
 *      is capped at 460 dp (139-149) — the header/bottom bar and the WebView teardown are the shell's now.
 *   2. The badge (80 dp), "The Hub" 34 sp bold, "Your world. Your server." 21 sp (150-153).
 *   3. "Connect to your Hub to watch, read, discover and pick up where you left off." 16 sp muted (154).
 *   4. A 24 dp panel holding the form (155).
 *   5. "Server address" label, then a single-line URI field pre-filled with the saved server or
 *      https://hub.tdgs.org, IME action Go, select-all on focus (156-163).
 *   6. "Allow an unencrypted HTTP connection", checked from the saved http flag (164-166).
 *   7. The feedback line, live region polite, starting at "Use your own server or keep the address above." (167-168).
 *   8. "Connect to The Hub", 54 dp tall (169).
 *   9. Submit: normalize (migrate), then /api/health; while checking the button reads "Connecting…", the field
 *      and the checkbox are disabled and the feedback is "Checking your Hub server…" (170-189).
 *  10. A rejected address or an unreachable server prints its own message in the feedback line, red (173, 182).
 *  11. On success: hide the keyboard, persist the server and the http flag, then leave (183-187).
 *  12. "Your content stays on your server. No cloud account needed." 13 sp muted (194).
 *  13. "Back to The Hub" only once a server exists (195).
 *  14. Enter/Go on the address submits (192).
 *
 * The decision itself (validation, migration, the health probe and every message) lives in
 * `ServerSetup.kt` and is unit-tested there; this file only draws and calls.
 */

/**
 * The Hub's server setup: the only way into an instance, and the only screen v0.1.29 showed before it had a
 * server to talk to.
 *
 * It reads the saved settings through [AppContainer] and writes them back through `SettingsStore`'s suspend
 * setters (`setServer`, `setHttpAllowed`). Nothing here navigates: on success the screen calls
 * [onConfigured] and the caller decides where that goes; [onBackToHub] is the Java's "Back to The Hub".
 *
 * @param onConfigured the address was accepted and persisted.
 * @param onBackToHub the cancel button, shown only when a server is already saved (`hasConnected`).
 */
@Composable
fun SetupScreen(
    modifier: Modifier = Modifier,
    onConfigured: (server: String) -> Unit = {},
    onBackToHub: () -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val container = remember(context) { context.appContainer() }
    val scope = rememberCoroutineScope()

    // The saved values, from the container's DataStore (the Java read SharedPreferences synchronously).
    var stored by remember { mutableStateOf<Settings?>(null) }
    LaunchedEffect(container) {
        val settings = container?.settings?.settings ?: return@LaunchedEffect
        settings.collect { value -> stored = value }
    }

    // Typed text and the checkbox survive rotation and process death; the form is seeded once, like the
    // Java set the EditText and the CheckBox once in showSetup.
    var address by rememberSaveable { mutableStateOf(SAMPLE_ADDRESS) }
    var httpAllowed by rememberSaveable { mutableStateOf(false) }
    var seeded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(stored) {
        val settings = stored ?: return@LaunchedEffect
        if (seeded) return@LaunchedEffect
        seeded = true
        address = prefillAddress(settings.server, settings.httpAllowed)
        httpAllowed = settings.httpAllowed
    }

    // Not saved: v0.1.29's in-flight check and its red message died with the screen, and so do these.
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // `if (attempt != connectionAttempt) return`: one check at a time, like the disabled button (`:180`).
    fun submit() {
        if (checking) return
        checking = true
        error = null
        val typed = address
        val allowHttp = httpAllowed
        val hub = container
        scope.launch {
            val decision = withContext(Dispatchers.IO) { configureServer(typed, allowHttp) }
            checking = false
            when (decision) {
                is SetupDecision.Rejected -> error = decision.message
                is SetupDecision.Configured -> {
                    view.hideKeyboard()
                    hub?.settings?.setServer(decision.server)
                    hub?.settings?.setHttpAllowed(decision.httpAllowed)
                    onConfigured(decision.server)
                }
            }
        }
    }

    val feedback: String = when {
        checking -> "Checking your Hub server…"
        else -> error ?: "Use your own server or keep the address above."
    }
    val feedbackColor = if (!checking && error != null) HubTheme.colors.bad else HubTheme.colors.textMuted

    BoxWithConstraints(modifier.fillMaxSize().background(HubTheme.colors.background)) {
        val minHeight = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = minHeight)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                    Image(
                        painter = painterResource(R.drawable.ic_badge),
                        contentDescription = null,
                        modifier = Modifier.size(80.dp),
                    )
                    Spacer(Modifier.height(28.dp))
                    Text(
                        text = "The Hub",
                        style = MaterialTheme.typography.headlineLarge,
                        color = HubTheme.colors.text,
                    )
                    Text(
                        text = "Your world. Your server.",
                        style = MaterialTheme.typography.titleLarge,
                        color = HubTheme.colors.text,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Connect to your Hub to watch, read, discover and pick up where you left off.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = HubTheme.colors.textMuted,
                    )
                    Spacer(Modifier.height(32.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(HubTheme.colors.panel, HubShapes.panel)
                            .padding(start = 20.dp, top = 22.dp, end = 20.dp, bottom = 20.dp),
                    ) {
                        Text(
                            text = "Server address",
                            style = MaterialTheme.typography.labelLarge,
                            color = HubTheme.colors.text,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = address,
                            onValueChange = { value -> address = value },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !checking,
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = SAMPLE_ADDRESS,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = HubTheme.colors.textMuted,
                                )
                            },
                            textStyle = MaterialTheme.typography.bodyLarge,
                            shape = HubShapes.card,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go,
                            ),
                            // `address.setOnEditorActionListener`: Go/Enter submits (`:192`).
                            keyboardActions = KeyboardActions(onGo = { submit() }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = HubTheme.colors.text,
                                unfocusedTextColor = HubTheme.colors.text,
                                disabledTextColor = HubTheme.colors.textMuted,
                                focusedContainerColor = HubTheme.colors.background,
                                unfocusedContainerColor = HubTheme.colors.background,
                                disabledContainerColor = HubTheme.colors.background,
                                focusedBorderColor = HubTheme.colors.accent,
                                unfocusedBorderColor = HubTheme.colors.line,
                                disabledBorderColor = HubTheme.colors.line,
                                cursorColor = HubTheme.colors.accent,
                            ),
                        )
                        Spacer(Modifier.height(10.dp))

                        // One focus stop for the whole row: on a remote, OK toggles the opt-in.
                        val httpInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRing(httpInteraction)
                                .toggleable(
                                    value = httpAllowed,
                                    enabled = !checking,
                                    role = Role.Checkbox,
                                    interactionSource = httpInteraction,
                                    indication = LocalIndication.current,
                                    onValueChange = { value -> httpAllowed = value },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = httpAllowed,
                                onCheckedChange = null,
                                enabled = !checking,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = HubTheme.colors.accent,
                                    uncheckedColor = HubTheme.colors.textMuted,
                                    checkmarkColor = HubTheme.colors.accentInk,
                                ),
                            )
                            Text(
                                text = "Allow an unencrypted HTTP connection",
                                style = MaterialTheme.typography.bodyMedium,
                                color = HubTheme.colors.textMuted,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.bodyMedium,
                            color = feedbackColor,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        Spacer(Modifier.height(18.dp))

                        val connectInteraction = remember { MutableInteractionSource() }
                        Button(
                            onClick = { submit() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .focusRing(connectInteraction),
                            enabled = !checking,
                            shape = HubShapes.card,
                            interactionSource = connectInteraction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HubTheme.colors.accent,
                                contentColor = HubTheme.colors.accentInk,
                            ),
                        ) {
                            Text(
                                text = if (checking) "Connecting…" else "Connect to The Hub",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }

                    Spacer(Modifier.height(22.dp))
                    Text(
                        text = "Your content stays on your server. No cloud account needed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = HubTheme.colors.textMuted,
                    )
                    // `hasConnected`: only an install that already has a server can go back to it.
                    if (!stored?.server.isNullOrEmpty()) {
                        Spacer(Modifier.height(18.dp))
                        TextButton(onClick = onBackToHub) {
                            Text(
                                text = "Back to The Hub",
                                style = MaterialTheme.typography.labelLarge,
                                color = HubTheme.colors.accent,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The theme's focus ring on whichever control holds focus (`HubFocus`/`HubTheme.focus`), so a D-pad user can
 * see where they are on the setup screen. `ui/common`'s `FocusCard` (N-12) will replace this with the full
 * ring + scale treatment; until it lands this is the token-driven stand-in, and it adds no colour of its own.
 */
@Composable
private fun Modifier.focusRing(interactionSource: MutableInteractionSource): Modifier {
    val focused by interactionSource.collectIsFocusedAsState()
    val focus = HubTheme.focus
    return if (focused) border(focus.borderWidth, focus.borderColor, HubShapes.card) else this
}

/** `hideSoftInputFromWindow(address.getWindowToken(), 0)` (`MainActivity.java:183`). */
private fun View.hideKeyboard() {
    val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    manager?.hideSoftInputFromWindow(windowToken, 0)
}

/** `HubApp.container`: the app's one dependency container (manual DI, no Hilt). */
private fun Context.appContainer(): AppContainer? = (applicationContext as? HubApp)?.container
