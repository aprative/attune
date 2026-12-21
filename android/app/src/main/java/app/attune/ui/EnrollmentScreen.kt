package app.attune.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private const val SAMPLE_SECONDS = 45

private val READING_PROMPTS = listOf(
    "The quick brown fox jumps over the lazy dog while the children watch from the porch.",
    "On Saturday morning we packed sandwiches, apples and a thermos of hot cocoa for the hike.",
    "Could you please pass me the blue cup? Thank you, that's exactly the one I wanted.",
    "I'm really proud of how hard you worked on that. Tell me about the part you liked most.",
    "Five big dogs ran through the yard, chasing a bright red ball under the old oak tree.",
)

private val TALK_PROMPTS = listOf(
    "Talk normally. What was the best part of today?",
    "Talk normally. What is your favourite animal, and why?",
    "Talk normally. Tell me about a dream you remember.",
    "Talk normally. What should we have for dinner this week?",
    "Talk normally. If you could go anywhere tomorrow, where would you go?",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnrollmentScreen(vm: MainViewModel, hasMicPermission: () -> Boolean, requestPermissions: () -> Unit) {
    val state by vm.enroll.collectAsState()
    val pairing by vm.pairing.collectAsState()
    var isMe by rememberSaveable { mutableStateOf(true) }
    var name by rememberSaveable { mutableStateOf("") }
    var talkNormally by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        when (val s = state) {
            is MainViewModel.EnrollState.Recording -> {
                val prompts = if (talkNormally) TALK_PROMPTS else READING_PROMPTS
                val perPrompt = SAMPLE_SECONDS / prompts.size
                val prompt = prompts[(s.elapsedSec / perPrompt).coerceAtMost(prompts.size - 1)]
                Section("Recording a voice sample for \"${s.label}\"") {
                    Text(if (talkNormally) "Talk naturally:" else "Read this aloud:", style = MaterialTheme.typography.bodyMedium)
                    Text(prompt, Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.headlineSmall)
                    LinearProgressIndicator(
                        progress = { s.elapsedSec / SAMPLE_SECONDS.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${SAMPLE_SECONDS - s.elapsedSec} s left", Modifier.padding(top = 6.dp))
                    OutlinedButton(onClick = vm::cancelEnrollment, Modifier.padding(top = 12.dp)) { Text("Cancel") }
                }
            }
            is MainViewModel.EnrollState.Done -> Section("Saved") {
                Text("The voice sample for \"${s.label}\" is encrypted and will upload when the phone is online.")
                Button(onClick = vm::resetEnrollment, Modifier.padding(top = 12.dp)) { Text("Record another person") }
            }
            is MainViewModel.EnrollState.Failed -> Section("Not saved") {
                Text(s.message, color = MaterialTheme.colorScheme.error)
                Button(onClick = vm::resetEnrollment, Modifier.padding(top = 12.dp)) { Text("Try again") }
            }
            MainViewModel.EnrollState.Idle -> {
                Section("Who is speaking?") {
                    Text("Record yourself (\"me\") first, then each family member. Each sample takes $SAMPLE_SECONDS seconds in a quiet room.")
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = isMe, onClick = { isMe = true; talkNormally = false }, label = { Text("me") })
                        FilterChip(selected = !isMe, onClick = { isMe = false }, label = { Text("Someone else") })
                    }
                    if (!isMe) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Name (e.g. Sarah, Leo)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !talkNormally, onClick = { talkNormally = false }, label = { Text("Read prompts") })
                            FilterChip(selected = talkNormally, onClick = { talkNormally = true }, label = { Text("Talk normally (kids)") })
                        }
                    }
                }
                val label = if (isMe) "me" else name.trim()
                Section("Record") {
                    if (pairing == null) Text("Pair the phone first so the sample can be encrypted.")
                    Button(
                        onClick = { if (hasMicPermission()) vm.startEnrollment(label, SAMPLE_SECONDS) else requestPermissions() },
                        enabled = pairing != null && label.isNotEmpty(),
                    ) { Text("Start $SAMPLE_SECONDS s recording") }
                }
            }
        }
    }
}
