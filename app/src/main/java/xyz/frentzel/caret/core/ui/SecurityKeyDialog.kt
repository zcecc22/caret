package xyz.frentzel.caret.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.ssh.fido.SecurityKeyPrompt
import xyz.frentzel.caret.ui.design.AlertDialog

/**
 * What [xyz.frentzel.caret.ssh.fido.SecurityKeyGate] is waiting for: a key to be connected, a
 * touch, or the PIN. The PIN goes to [onPin] as a fresh array, which the gate wipes after use.
 */
@Composable
fun SecurityKeyDialog(
    prompt: SecurityKeyPrompt,
    onPin: (CharArray) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pin = remember(prompt) { TextFieldState() }

    AlertDialog(
        modifier = modifier,
        onDismissRequest = {},
        secure = prompt is SecurityKeyPrompt.Pin,
        title = {
            Text(
                when (prompt) {
                    is SecurityKeyPrompt.Connect -> "Connect your Security Key"
                    is SecurityKeyPrompt.Touch -> "Touch your Security Key"
                    is SecurityKeyPrompt.Pin -> "Security Key PIN"
                },
            )
        },
        text = {
            // A request with a long command is taller than a small screen.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The Key, or for the agent the whole request: it is what a touch agrees to, so body text.
                Text(prompt.label)
                when (prompt) {
                    is SecurityKeyPrompt.Connect -> {
                        Text("Plug it in, or hold it against the back of the phone.")
                        // Caret is waiting on the key, not stuck.
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is SecurityKeyPrompt.Touch -> {
                        Text("If it blinks, touch it. Over NFC, keep holding it to the phone.")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is SecurityKeyPrompt.Pin -> {
                        Text(
                            if (prompt.wrong) {
                                "Wrong PIN. ${prompt.retries} attempts left before the Security Key locks."
                            } else {
                                listOfNotNull("Enter the Security Key's PIN.", prompt.retries?.let { "$it attempts left." })
                                    .joinToString(" ")
                            },
                            color = if (prompt.wrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                        OutlinedSecureTextField(
                            state = pin,
                            label = { Text("PIN") },
                            modifier = Modifier.fillMaxWidth(),
                            // A FIDO2 PIN can hold letters, so the full keyboard.
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (prompt is SecurityKeyPrompt.Pin) {
                TextButton(
                    onClick = {
                        val chars = CharArray(pin.text.length) { pin.text[it] }
                        pin.clearText()
                        onPin(chars)
                    },
                    enabled = pin.text.isNotEmpty(),
                ) { Text("Unlock") }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
