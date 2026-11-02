package com.example.myapplication3.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.v5.*

/**
 * Per-protocol setup (V5_MCU_APP_SPEC A2, A3, A4): line settings, stream/record mode with the
 * one-line reason and record capacity, and the protocol's trigger. Changes are applied together
 * with Save (one restart on the board).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProtocolSetupScreen(protocol: Protocol, viewModel: MainViewModel, onBack: () -> Unit) {
    val all by viewModel.settings.collectAsStateWithLifecycle()
    val triggers by viewModel.triggers.collectAsStateWithLifecycle()
    val selected by viewModel.selectedProtocol.collectAsStateWithLifecycle()
    val translationMode by viewModel.getTranslationMode(protocol.label).collectAsState(TranslationMode.NORMAL)

    var draft by remember(all) { mutableStateOf(all.forProtocol(protocol)) }
    var trigger by remember(triggers) { mutableStateOf(triggers[protocol] ?: TriggerConfig.None) }
    var triggerText by remember(triggers) { mutableStateOf(triggerToText(triggers[protocol] ?: TriggerConfig.None)) }
    var canExtended by remember(triggers) { mutableStateOf((triggers[protocol] as? TriggerConfig.Can)?.extended ?: false) }
    var line by remember(triggers) { mutableStateOf((triggers[protocol] as? TriggerConfig.Bytes)?.line ?: Line.RX_OR_MOSI) }
    var dioEdges by remember(triggers) { mutableStateOf((triggers[protocol] as? TriggerConfig.Dio)?.edges ?: emptyMap()) }

    val settingsError = when (val d = draft) {
        is UartSettings -> d.validate()
        is CanSettings -> d.validate()
        is SpiSettings -> d.validate()
        is I2cSettings -> d.validate()
        else -> null
    }
    val parsedTrigger: TriggerConfig? = parseTrigger(protocol, triggerText, canExtended, line, dioEdges)
    val triggerError = when {
        parsedTrigger == null -> "Enter a hex value"
        else -> TriggerEncoder.validate(protocol, parsedTrigger)
    }
    val estimate = StreamCutoff.estimate(draft)
    val capacity = StreamCutoff.recordCapacity(draft)
    val dirty = draft != all.forProtocol(protocol) || parsedTrigger != (triggers[protocol] ?: TriggerConfig.None)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${protocol.label} setup") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(
                        onClick = {
                            viewModel.updateSettings(draft)
                            parsedTrigger?.let { viewModel.updateTrigger(protocol, it) }
                            onBack()
                        },
                        enabled = settingsError == null && triggerError == null,
                        modifier = Modifier.testTag("save")
                    ) { Text("Save") }
                }
            )
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selected == protocol && dirty) {
                AssistChip(onClick = {}, label = { Text("Saving restarts the capture and clears the live view") },
                    leadingIcon = { Icon(Icons.Default.Info, null) })
            }

            SectionTitle("Line settings")
            when (val d = draft) {
                is UartSettings -> UartControls(d) { draft = it }
                is CanSettings -> CanControls(d) { draft = it }
                is SpiSettings -> SpiControls(d) { draft = it }
                is I2cSettings -> I2cControls(d) { draft = it }
                else -> DioInfo()
            }
            settingsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            HorizontalDivider()
            SectionTitle("Capture mode")
            ModeCard(estimate, capacity)

            HorizontalDivider()
            SectionTitle(if (protocol == Protocol.DIO) "Trigger (app-side)" else "Trigger")
            Text(
                if (protocol == Protocol.DIO) "Used by the app to start a recording on streamed data."
                else if (estimate.streamAllowed) "Stream mode: the app watches streamed data and starts recording on a match."
                else "Record mode: sent to the board, which records from the matching ${unitWord(protocol)}.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when (protocol) {
                Protocol.CAN -> {
                    OutlinedTextField(triggerText, { triggerText = it }, label = { Text("Trigger on this CAN ID (hex, empty = none)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth().testTag("trigger_text"))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!canExtended, { canExtended = false }, { Text("Standard 11-bit") })
                        FilterChip(canExtended, { canExtended = true }, { Text("Extended 29-bit") })
                    }
                }
                Protocol.I2C -> OutlinedTextField(triggerText, { triggerText = it }, label = { Text("Trigger on this address (7-bit hex, empty = none)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("trigger_text"))
                Protocol.SPI, Protocol.UART -> {
                    OutlinedTextField(triggerText, { triggerText = it }, label = { Text("Trigger on byte(s), 1–4 hex bytes (empty = none)") },
                        placeholder = { Text("e.g. AA 55") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("trigger_text"))
                    val uart = draft as? UartSettings
                    if (protocol == Protocol.SPI || uart?.iface?.hasLinePicker == true) {
                        val names = if (protocol == Protocol.SPI) "MOSI" to "MISO" else "RX" to "TX"
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(line == Line.RX_OR_MOSI, { line = Line.RX_OR_MOSI }, { Text("on ${names.first}") })
                            FilterChip(line == Line.TX_OR_MISO, { line = Line.TX_OR_MISO }, { Text("on ${names.second}") })
                        }
                    } else {
                        Text("RS-485 has one line; the trigger watches it.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Protocol.DIO -> DioTriggerControls(dioEdges) { dioEdges = it }
            }
            triggerError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            HorizontalDivider()
            SectionTitle("Translation view")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TranslationMode.entries.forEach { mode ->
                    FilterChip(mode == translationMode, { viewModel.setTranslationMode(protocol.label, mode) }, { Text(mode.name) })
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

private fun unitWord(p: Protocol) = when (p) {
    Protocol.CAN -> "frame"; Protocol.I2C -> "transaction"; Protocol.SPI -> "transfer"; else -> "byte"
}

private fun triggerToText(t: TriggerConfig): String = when (t) {
    is TriggerConfig.Can -> "%X".format(t.id)
    is TriggerConfig.I2c -> "%02X".format(t.address)
    is TriggerConfig.Bytes -> t.pattern.joinToString(" ") { "%02X".format(it) }
    else -> ""
}

private fun parseTrigger(p: Protocol, text: String, ext: Boolean, line: Line, edges: Map<Int, DioEdge>): TriggerConfig? {
    if (p == Protocol.DIO) return if (edges.values.all { it == DioEdge.OFF }) TriggerConfig.None else TriggerConfig.Dio(edges.filterValues { it != DioEdge.OFF })
    if (text.isBlank()) return TriggerConfig.None
    return when (p) {
        Protocol.CAN -> TriggerEncoder.parseHex(text)?.let { TriggerConfig.Can(it, ext) }
        Protocol.I2C -> TriggerEncoder.parseHex(text)?.let { TriggerConfig.I2c(it.toInt()) }
        else -> TriggerEncoder.parseHexBytes(text)?.let { TriggerConfig.Bytes(it, line) }
    }
}

@Composable
private fun SectionTitle(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

@Composable
private fun ModeCard(e: StreamCutoff.Estimate, cap: StreamCutoff.Capacity) {
    val ok = e.streamAllowed
    Card(colors = CardDefaults.cardColors(containerColor = if (ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("mode_card")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (ok) "Stream (live)" else "Record only (on the board)", fontWeight = FontWeight.Bold)
            if (e.protocol == com.example.myapplication3.v5.Protocol.DIO) {
                Text("DIO is slow: always streams.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Full-bus estimate: Bluetooth ${StreamCutoff.mbps(e.bleBps)} (limit ${StreamCutoff.mbps(e.bleLimitBps.toDouble())}), " +
                    "FPGA link ${StreamCutoff.mbps(e.linkBps)} (limit ${StreamCutoff.mbps(e.linkLimitBps.toDouble())})",
                    style = MaterialTheme.typography.bodySmall)
                e.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(cap.text, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(label: String, options: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(o == selected, { onPick(o) }, { Text(name(o)) }) }
    }
}

@Composable
private fun NumberField(label: String, value: Int, onValue: (Int) -> Unit, tag: String) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t.filter { it.isDigit() }.take(8); text.toIntOrNull()?.let(onValue) ?: onValue(0) },
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().testTag(tag)
    )
}

@Composable
private fun UartControls(s: UartSettings, onChange: (UartSettings) -> Unit) {
    ChoiceRow("Interface", UartInterface.entries, s.iface, { it.label }) { onChange(s.copy(iface = it)) }
    Text("${s.iface.label}: ${if (s.iface.lines == 2) "RX and TX shown as two lanes" else "one line"} · baud ${"%,d".format(s.iface.minBaud)}–${"%,d".format(s.iface.maxBaud)}",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    NumberField("Baud", s.baud, { onChange(s.copy(baud = it)) }, "baud")
    ChoiceRow("Common", UartSettings.COMMON_BAUDS.filter { s.iface.baudAllowed(it) }, s.baud, { "%,d".format(it) }) { onChange(s.copy(baud = it)) }
    ChoiceRow("Data bits", UartSettings.DATA_BITS.toList(), s.dataBits, { it.toString() }) { onChange(s.copy(dataBits = it)) }
    ChoiceRow("Parity", UartParity.entries, s.parity, { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }) { onChange(s.copy(parity = it)) }
    ChoiceRow("Stop bits", listOf(1, 2), s.stopBits, { it.toString() }) { onChange(s.copy(stopBits = it)) }
    Text("Format: ${s.formatName}", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun CanControls(s: CanSettings, onChange: (CanSettings) -> Unit) {
    ChoiceRow("Bit rate (classic CAN)", CanSettings.BITRATES, s.bitrate, { if (it >= 1_000_000) "1M" else "${it / 1000}k" }) { onChange(s.copy(bitrate = it)) }
    Text("Sample point fixed at ${CanSettings.SAMPLE_POINT_PERCENT} %. 11-bit and 29-bit IDs are both decoded.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SpiControls(s: SpiSettings, onChange: (SpiSettings) -> Unit) {
    ChoiceRow("Mode (CPOL/CPHA)", listOf(0, 1, 2, 3), s.mode, { "Mode $it" }) { onChange(s.copy(mode = it)) }
    ChoiceRow("Bit order", listOf(false, true), s.lsbFirst, { if (it) "LSB first" else "MSB first" }) { onChange(s.copy(lsbFirst = it)) }
    ChoiceRow("CS active", listOf(false, true), s.csActiveHigh, { if (it) "High" else "Low" }) { onChange(s.copy(csActiveHigh = it)) }
    NumberField("Bus clock (Hz)", s.clockHz, { onChange(s.copy(clockHz = it)) }, "spi_clock")
    ChoiceRow("Common", SpiSettings.COMMON_CLOCKS, s.clockHz, ::hz) { onChange(s.copy(clockHz = it)) }
    Text("The board warns if the real clock is faster than this.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun I2cControls(s: I2cSettings, onChange: (I2cSettings) -> Unit) {
    NumberField("Bus clock (Hz)", s.clockHz, { onChange(s.copy(clockHz = it)) }, "i2c_clock")
    ChoiceRow("Common", I2cSettings.COMMON_CLOCKS, s.clockHz, ::hz) { onChange(s.copy(clockHz = it)) }
    Text("No line settings: the clock comes from the bus. The board warns if it is faster than this.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DioInfo() {
    Text("No settings: pins are fixed and a 5 ms glitch filter is preset.", style = MaterialTheme.typography.bodyMedium)
    (0..7).forEach { bit ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(DioSettings.channelName(bit))
            Text(if (bit == DioSettings.UNAVAILABLE_BIT) "unavailable (used by the clock PLL)" else "sampled",
                color = if (bit == DioSettings.UNAVAILABLE_BIT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DioTriggerControls(edges: Map<Int, DioEdge>, onChange: (Map<Int, DioEdge>) -> Unit) {
    DioSettings.CHANNEL_BITS.forEach { bit ->
        Text(DioSettings.channelName(bit), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DioEdge.entries.forEach { e ->
                FilterChip((edges[bit] ?: DioEdge.OFF) == e, { onChange(edges + (bit to e)) }, { Text(e.label) })
            }
        }
    }
}

fun hz(v: Int): String = when {
    v >= 1_000_000 && v % 1_000_000 == 0 -> "${v / 1_000_000} MHz"
    v >= 1_000_000 -> "%.1f MHz".format(v / 1e6)
    v >= 1000 -> "${v / 1000} kHz"
    else -> "$v Hz"
}
